package install

import (
	"os"
	"path/filepath"
)

// A Linux target is not an Android target. These are individual adapter
// releases tested with AntiGem's bundled ARM64 loader, not a libc guess.
const termuxTarget = "android-aarch64"
const publicRegistry = "https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json"

func termuxBinary(s Source) bool {
	if s.Origin != publicRegistry || s.Preview || s.Kind != "binary" {
		return false
	}
	switch s.ID {
	case "amp-acp":
		return s.Version == "0.14.0" && s.Target == "linux-aarch64" && s.Command == "./amp-acp" &&
			s.URL == "https://github.com/tao12345666333/amp-acp/releases/download/v0.14.0/amp-acp-linux-aarch64.tar.gz" &&
			s.Digest == "2ba36221b8bf98dea44f84efa5e3ad5f533f288cad2c0db4d64adec4771fbc5c"
	case "antigravity-acp":
		return s.Version == "1.6.2" && s.Target == "linux-aarch64" && s.Command == "./antigravity" &&
			s.URL == "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.2-5702762789470208/linux-arm/cli_linux_arm64.tar.gz" &&
			s.Digest == "857296f25ea145a2f435690a67bb9b5ffabcf1d6d9841be3d03a3a0cd0b25a69"
	case "autohand":
		return s.Version == "0.9.16" && s.Target == "linux-aarch64" && s.Command == "./autohand" &&
			s.URL == "https://github.com/autohandai/code-cli/releases/download/v0.9.16/autohand-linux-arm64.tar.gz" &&
			s.Digest == "4546040b6a7f1b7918e9bf87ece05a1fa1f8cf1ef75561e9cc7f7684ac782e7b"
	case "bob":
		return s.Version == "2.2.0" && s.Target == "termux-node" && s.Command == "./package/dist/bob.js" &&
			s.URL == "https://registry.npmjs.org/@ibm/bob/-/bob-2.2.0.tgz" &&
			s.Digest == "b56573d7b4eda940d32ddc066c0fbf24825eb04e211193cf2c2be9d54f40e60e"
	case "cline":
		return s.Version == "3.0.77" && s.Target == "linux-aarch64" && s.Command == "./package/bin/cline" &&
			s.URL == "https://registry.npmjs.org/@cline/cli-linux-arm64/-/cli-linux-arm64-3.0.77.tgz" &&
			s.Digest == "70e6827997453dcf71dcdc4c6e6ca2f60fc486ef41d5046a1b8f5e41f96ec604"
	case "codex-acp":
		return s.Version == "2.18.0" && s.Target == "termux-bun" && s.Command == "./package/dist/index.js" &&
			s.URL == "https://registry.npmjs.org/@agentclientprotocol/codex-acp/-/codex-acp-2.18.0.tgz" &&
			s.Digest == "f48fb195c509ddff3e9f881470bb96398f9decf449a87cb02f92567110aceb13"
	case "factory-droid":
		return s.Version == "1.42.0" && s.Target == "linux-aarch64" && s.Command == "./package/bin/droid" &&
			s.URL == "https://registry.npmjs.org/@factory/cli-linux-arm64/-/cli-linux-arm64-1.42.0.tgz" &&
			s.Digest == "7eff0dead35dbe27f01e64f40f83ae2b2fa911c8b22cc1b522c774737e5f3cec"
	case "gemini":
		return s.Version == "0.74.1" && s.Target == "termux-node" && s.Command == "./package/bundle/gemini.js" &&
			s.URL == "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.74.1.tgz" &&
			s.Digest == "12d15ca4ec5e94022ef7a82ea18328beb3c785d3cdb5fc1c42504f84bf2ae412"
	case "qwen-code":
		return s.Version == "0.33.1" && s.Target == "termux-node" && s.Command == "./package/cli-entry.js" &&
			s.URL == "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.33.1.tgz" &&
			s.Digest == "9aafa5a72267e8006c3934b85ecbddeb7094388029dfa89f13b9b6737e92c96f"
	case "gitlab-duo":
		return s.Version == "10.11.0" && s.Target == "linux-aarch64" && s.Command == "./duo-linux-arm64" &&
			s.URL == "https://gitlab.com/api/v4/projects/46519181/packages/generic/duo-cli/10.11.0/duo-linux-arm64" &&
			s.Digest == "861179b322affb8e5211ed83971838a47892fe8b5b740af12b96bb1e07766372"
	case "stakpak":
		return s.Version == "0.3.88" && s.Target == "linux-aarch64" && s.Command == "./stakpak" &&
			s.URL == "https://github.com/stakpak/agent/releases/download/v0.3.88/stakpak-linux-aarch64.tar.gz" &&
			s.Digest == "8312b611b5a635ea7411555f082b0fb3b6d644f99007d2c6a1f30fc6c13e725d"
	case "minimax-code":
		return s.Version == "0.9.2" && s.Target == "termux-bun" && s.Command == "./package/cli.js" &&
			s.URL == "https://registry.npmjs.org/@minimax-ai/code/-/code-0.9.2.tgz" &&
			s.Digest == "b24d7dfbda32233cd0f0a65be82bd5ae1ed42bceb8e61832c817f441934dbd37"
	case "kimi-code":
		return s.Version == "2.11.1" && s.Target == "termux-bun" && s.Command == "./package/dist/main.mjs" &&
			s.URL == "https://registry.npmjs.org/@moonshot-ai/kimi-code/-/kimi-code-2.11.1.tgz" &&
			s.Digest == "7ca2bb7e694a01565705215dbc473837dd879780d4d78899f2d61f5e59045465"
	}
	return false
}

// A static executable does not need an interpreter. Always call termuxBinary
// first so neither its filename nor a host label can opt into this path.
func termuxDirect(source Source) bool {
	return source.ID == "stakpak"
}

// Resolve the host's own loader. No program, loader path or library search
// path can be supplied by a catalog entry or an installation override.
func termuxLoader(source Source) (string, error) {
	prefix := os.Getenv("PREFIX")
	if !filepath.IsAbs(prefix) || filepath.Base(prefix) != "usr" {
		return "", ErrRuntime
	}
	// /data/data and /data/user/0 may refer to the same app directory.
	// Canonicalize that parent, then reject links inside the runtime paths.
	prefix, err := filepath.EvalSymlinks(prefix)
	if err != nil || filepath.Base(prefix) != "usr" {
		return "", ErrRuntime
	}
	path := filepath.Join(prefix, "glibc", "lib", "ld-linux-aarch64.so.1")
	switch source.Target {
	case "termux-bun":
		path = filepath.Join(prefix, "bin", "bun")
		if source.ID == "codex-acp" {
			info, err := os.Lstat(filepath.Join(prefix, "bin", "codex"))
			if err != nil || !info.Mode().IsRegular() || info.Mode().Perm()&0111 == 0 ||
				info.Mode()&(os.ModeSetuid|os.ModeSetgid|0022) != 0 {
				return "", ErrRuntime
			}
		}
	case "termux-node":
		path = filepath.Join(prefix, "bin", "node")
	}
	real, err := filepath.EvalSymlinks(path)
	if err != nil || real != path {
		return "", ErrRuntime
	}
	return path, nil
}

func loaderArgs(source Source, loader, program string) []string {
	switch source.Target {
	case "termux-bun":
		return []string{"--no-install", "--no-env-file", program}
	case "termux-node":
		return []string{program}
	}
	return []string{"--library-path", filepath.Dir(loader), program}
}
