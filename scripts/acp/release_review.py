"""Record local ACP inputs. This tool has no signing or publication path."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

import ledger

ROOT = ledger.ROOT.parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from release_version import release

# The values are test targets, not a promise to ship these packages.
TARGETS = {
    "android-arm64": "device and installed update",
    "android-arm64-chroot": "chroot runtime, companion and installed update",
    "android-arm64-termux": "Termux runtime and installed update",
    "android-x86_64": "device, native bundle and installed update",
    "android-armv7-remote-only": "remote-only eligibility and paired device",
    "macos-x86_64": "signed package, keychain, accessibility and live trials",
    "macos-arm64": "native device, signing and live trials",
    "windows-x86_64": "native installer, service and live trials",
    "windows-arm64": "target decision, installer and live trials",
    "linux-glibc-x86_64": "native package, upgrade and live trials",
    "linux-glibc-arm64": "native package, upgrade and live trials",
    "linux-musl-x86_64": "runtime eligibility and package policy",
    "linux-musl-arm64": "runtime eligibility and package policy",
    "linux-headless-x86_64": "operator recovery, signed artifact and linked clients",
    "linux-headless-arm64": "operator recovery, signed artifact and linked clients",
}
FEATURES = ("v1", "v2-preview", "experimental", "managed", "device-link", "app-callers", "distribution")
INPUTS = (
    "version.json", "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties",
    "gradle/wrapper/gradle-wrapper.jar", "gradle.properties", "desktop/gradle.properties",
    "settings.gradle.kts", "desktop/settings.gradle.kts", ".gitmodules",
    ".github/workflows/release.yml", "scripts/release_version.py", "scripts/publish_updates.py",
    "scripts/publish_app_guide.py", "agy_ide_bridge/go.mod", "agy_ide_bridge/go.sum",
    "app/src/main/AndroidManifest.xml", "app/src/main/guide/app.md", "app/src/main/assets/i18n/en.json",
    "scripts/acp/lock.json", "scripts/acp/spec/LICENSE", "scripts/acp/spec/README.md",
    "scripts/acp/probe/go.mod", "scripts/acp/probe/go.sum", "LICENSE", "SECURITY.md",
    "docs/acp_docs/release/PRIVACY.md", "docs/acp_docs/release/OPERATIONS.md",
    "docs/acp_docs/release/go-notices.tsv", "scripts/acp/notice_inventory.py",
    "scripts/acp/release_review.py", "scripts/acp/smoke.py", "scripts/acp/rollback.py",
    "docs/acp_docs/qualification/methods.tsv", "docs/acp_docs/qualification/sources.tsv",
)
SOURCE_SETS = {
    "go-host": ("agy_ide_bridge/main.go", "agy_ide_bridge/pkg/**/*.go"),
    "android": ("app/src/main/java/**/*.kt", "app/src/main/java/**/*.java"),
    "desktop": ("desktop/desktopApp/src/main/kotlin/**/*.kt",),
    "shared": ("chat-engine/src/main/**/*.kt", "chat-models/src/main/**/*.kt", "i18n-core/src/main/**/*.kt",
               "wire-proto/src/main/**/*.proto", "pet-engine/src/main/**/*.kt"),
    "build": ("buildSrc/src/main/**/*.kt", "desktop/buildSrc/src/main/**/*.kt"),
}


def sha(file):
    if file.is_symlink() or not file.is_file():
        raise ValueError("invalid source file: " + file.name)
    return hashlib.sha256(file.read_bytes()).hexdigest()


def sources(root, patterns):
    files = sorted(set(p for pattern in patterns for p in root.glob(pattern)
                       if not p.name.endswith("_test.go")))
    if not files:
        raise ValueError("empty source set")
    entries = {file.relative_to(root).as_posix(): sha(file) for file in files}
    return dict(count=len(entries), sha256=ledger.digest(ledger.canonical(entries).encode()))


def pins(root):
    raw = subprocess.check_output(["git", "ls-files", "--stage", "--", "termux-am", "termux-terminal-emulator"],
                                  cwd=root, text=True)
    values = {}
    for line in raw.splitlines():
        mode, commit, stage, name = line.split()
        if mode != "160000" or stage != "0":
            raise ValueError("unresolved submodule pin")
        values[name] = commit
    if set(values) != {"termux-am", "termux-terminal-emulator"}:
        raise ValueError("missing submodule")
    return values


def snapshot(root=ROOT):
    version, channel = release(json.loads((root / "version.json").read_bytes(), object_pairs_hook=ledger.unique_object))
    dependencies = set(INPUTS)
    for pattern in ("build.gradle.kts", "*/build.gradle.kts", "desktop/*/build.gradle.kts",
                    "app/src/main/resources/ai/antigem/acp/*", "app/src/main/assets/licenses/*"):
        dependencies.update(path.relative_to(root).as_posix() for path in root.glob(pattern) if path.is_file())
    spec = root / "scripts/acp/spec"
    lock = json.loads((root / "scripts/acp/lock.json").read_bytes(), object_pairs_hook=ledger.unique_object)
    if ledger.load(spec)[1] != lock:
        raise ValueError("protocol input drift")
    go = (root / "agy_ide_bridge/go.mod").read_text()
    wrapper = (root / "gradle/wrapper/gradle-wrapper.properties").read_text()
    base = root / "app/src/main/java/ai/antigem/data/agent/acp"
    files = {
        "bridge": (root / "agy_ide_bridge/pkg/acp/wire.go", r"const ContractVersion = (\d+)"),
        "identity": (base / "AcpIdentityStore.kt", r"const val VERSION = (\d+)"),
        "profile": (base / "AcpDocuments.kt", r'put\("formatVersion", (\d+)\)'),
        "profileEnvelope": (base / "AcpProfileStore.kt", r'val version: Int = (\d+)'),
        "thread": (base / "AcpThread.kt", r'val version:Int=(\d+)'),
        "catalog": (base / "AcpCatalogStore.kt", r'val schema: Int = (\d+)'),
        "receipts": (root / "agy_ide_bridge/pkg/acp/journal.go", r"PRAGMA user_version=(\d+)"),
        "reports": (root / "agy_ide_bridge/pkg/acp/reports.go", r"PRAGMA user_version=(\d+)"),
        "managed": (root / "agy_ide_bridge/pkg/acp/internal/install/store.go", r"State\{Schema: (\d+)"),
    }
    schemas = {}
    for name, (path, pattern) in files.items():
        values = set(re.findall(pattern, path.read_text()))
        if len(values) != 1:
            raise ValueError("review schema reader: " + name)
        schemas[name] = int(values.pop())
    return {
        "format": 1, "purpose": "local review only", "channel": channel,
        "app": version["version_name"], "code": version["version_code"],
        "go": re.search(r"^go ([0-9.]+)$", go, re.M)[1],
        "gradle": re.search(r"gradle-([0-9.]+)-bin.zip", wrapper)[1],
        "jdk": 21, "schemas": schemas, "protocol": lock,
        "dependenciesAndNotices": {name: sha(root / name) for name in sorted(dependencies)},
        "sourceGroups": {name: sources(root, patterns) for name, patterns in SOURCE_SETS.items()},
        "submodules": pins(root),
        "runtimePolicy": {
            "v1": "default for a new reviewed profile", "v2": "opt-in preview",
            "experimental": "disabled", "vendor": "reviewed display only",
            "previewHold": "ANTIGEM_ACP_DISABLE_PREVIEW", "operatorHolds": "ANTIGEM_ACP_HOLD",
            "caller": "explicit per session and per assignment",
        },
        "targets": {name: {"pending": reason, "reviewer": None, "signature": None,
                           "decision": {flag: "withhold" for flag in FEATURES}}
                    for name, reason in TARGETS.items()},
    }


def changes(expected, actual):
    return [key for key in sorted(set(expected) | set(actual))
            if key not in expected or key not in actual or ledger.canonical(expected[key]) != ledger.canonical(actual[key])]


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    mode = cli.add_mutually_exclusive_group(required=True)
    mode.add_argument("--record", type=Path, help="write a new, unsigned local input record")
    mode.add_argument("--compare", type=Path, help="identify changed input groups")
    args = cli.parse_args()
    current = snapshot()
    if args.record:
        with args.record.open("x", encoding="utf-8") as file:
            print(json.dumps(current, indent=2, sort_keys=True), file=file)
        print("Local input snapshot created. Distribution withheld.")
        return
    diff = changes(json.loads(args.compare.read_bytes(), object_pairs_hook=ledger.unique_object), current)
    print(json.dumps({"changed": diff, "distribution": "withhold"}))
    raise SystemExit(int(bool(diff)))


if __name__ == "__main__":
    main()
