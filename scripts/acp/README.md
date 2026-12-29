# ACP offline qualification

Run from the app root after preparing the reviewed Go toolchain and dependencies. The input files never enter the app bundle. [Provenance](spec/README.md) · [Delivery plan](../../docs/acp_docs/ROADMAP.md) · [Results](../../docs/acp_docs/EVIDENCE.md)

```sh
python3 -B scripts/acp/ledger.py
python3 -B scripts/acp/test_ledger.py
python3 -B scripts/acp/generate.py --check
(cd agy_ide_bridge && GOPROXY=off go test -race ./pkg/acp/...)
```

`ledger.py --rows` produces a reproducible JSON Lines ledger. Each ID addresses one published method, structural rule, capability, error, discriminator, description or manually reviewed ordering requirement. Description hashes point back to the exact schema text. `side` gives the receiving side when declared, otherwise shared. `owner` and `fixture` identify the implementing phase and test family. The inventory deliberately leaves all baseline rows pending and every experimental difference disabled. Read actual evidence independently. The field count includes schema metadata and repeated shapes.

For updates, prepare separate candidate v1 and v2 directories in the same layout. Run `ledger.py --compare CANDIDATE_ROOT`. Exit 1 reports a change, including removals. Read prose and license changes and update the metadata, phase assignments, tests and prose obligations. Review `ledger.py --print-lock` before replacing the lock. Only then run `generate.py` and review its baseline method and update tables. Never promote experimental input by copying it over the baseline. Run the same comparison with the original inputs to exercise rollback.

## Isolated candidate probe

The nested module pins SDKs for comparison only. It does not affect the bridge module. Prepare its module cache separately, then run offline with the same Go release as the bridge. All responses are synthetic. No vendor CLI or real account is involved.

```sh
cd scripts/acp/probe
out=$(mktemp -d)
for choice in ironpark coder local
do
    GOPROXY=off go build -trimpath -tags "$choice" -ldflags="-s -w" -o "$out/$choice" .
    wc -c < "$out/$choice"
    xz -6c "$out/$choice" | wc -c
    for run in 1 2 3 4 5
    do
        "$out/$choice"
    done
done
```

The probe compares one common prompt-response decode, a malformed response, and v2 acceptance and unfamiliar update retention where implemented. The local version decodes just the tested fields. Do not extrapolate these numbers to full conformance or whole-app memory. A missing capability is reported separately.

For compiler comparisons build the same bridge revision and embedded app version in an isolated copy. Include the shared Device Link test resources at their original relative paths. Use default short socket paths. Change the compiler first, then the module directive. In the bridge directory use `CGO_ENABLED=0 go build -ldflags="-s -w -checklinkname=0" -o OUTPUT main.go` for each Linux baseline. On Linux, `python3 -B scripts/acp/idle.py OLD COMPILER DIRECTIVE` from the app root runs only those trusted bridge builds in Link-only mode using private temporary Unix sockets. It records five alternating samples, reads process RSS after 250 ms and checks shutdown. This is a short host baseline. Physical-device costs require the separate campaign in ACP22.

## Private host smoke check

From the app root, pass the absolute path of a trusted locally built Linux bridge to `python3 -B scripts/acp/smoke.py`. It starts one loopback-only instance using an empty temporary home and a fresh bridge credential. It disables the vendor managers, verifies that an uncredentialed request is rejected, and exercises review, decline, explicit launch, heartbeat, detach, reattachment and termination of the built-in inert agent. The process exits before its test state is removed. Do not point this check at an existing instance.

## Kotlin integration tests

For the Android JVM and desktop tests, set `ANTIGEM_ACP_TEST_BRIDGE` to the absolute path of a freshly compiled, trusted host executable. It must run on the test machine. Build it with the current app version embedded. The tests create an isolated home, select loopback, turn off the vendor managers and discard logs. The launcher is never installed. The tests that require it use an explicit assumption when the variable is absent. A skipped case is not runtime evidence. Re-run the test task if only the binary changed.

Run `:app:testDebugUnitTest --tests '*Acp*Test'` and `-p desktop :desktopApp:test --tests '*Acp*Test'` through the app wrapper. Inspect the XML results to ensure the process-backed cases actually ran. The shared backend fixture detaches before the first event, reattaches to the original process and exercises both decision outcomes, stop, one terminal callback per turn and read-only local history. The desktop Compose case drives the actual review, input, approval and windowed feed.

## Offline catalog

Run `python3 -B scripts/acp/catalog.py` for denominators or use `--rows` for an ID ledger of the exact embedded registry and separate directory. `--candidate FILE` compares a local candidate against the registry by ID, release, routes, missing digests and normalized metadata. It returns 1 if any changed. Treat candidate input as data. Verify terms, stable channel, review date and digest before replacing any seed or pin. Keep release and negotiated protocol independent.

The shared `AcpCatalogTest` fixtures include one deliberately damaged source, 10,000 future records, network and credential canaries and isolated manual records. The Compose browser test uses an endpoint that fails if consulted. Only the separate example tests use the compiled bridge.

## Account peer

For the shared account tests also set `ANTIGEM_ACP_TEST_PEER` to an absolute temporary file and build it with `go test -c -o "$ANTIGEM_ACP_TEST_PEER" ./pkg/acp` from the bridge module. Keep it outside all working trees. This is the synthetic Go test executable. Its `--acp-auth-peer` branch serves both dialects. A second private PTY invocation exercises the temporary login prompt. The browser test only checks a synthetic URL in an injected callback. It never visits a site, opens a provider account or requests a credential. The app test process must also have `ANTIGEM_ACP_TEST_BRIDGE` as above.

## ACP20 compatibility review

Run these offline in the app checkout. The candidate directory uses the same v1 and v2 layout as `spec`. If normative obligations change, export the current rules, edit the separate candidate copy and keep the original lock unchanged.

```sh
python3 -B scripts/acp/test_compatibility.py
python3 -B scripts/acp/compatibility.py
python3 -B scripts/acp/compatibility.py --probe v2/method/agentMethods/session/rewind
python3 -B scripts/acp/compatibility.py --obligations > "$candidate/obligations.json"
python3 -B scripts/acp/compatibility.py --compare "$candidate"
```

The inventory covers each draft method by recipient, each changed capability and each discriminator or enum difference. Each fixture switch is independent. Repeat `--probe` to emit additional inert inputs. The switch cannot change the bridge. Review descriptions, ordering rules and transport changes even if the type shape stays stable. A different input digest, retired item, addition or changed obligation returns status 1. A malformed candidate fails closed. Specifying the original `spec` as candidate after a trial should yield no changes. Use `ledger.py --compare` for the detailed before and after values.

`TestDraftSurfacesDoNotGrantAuthority` reads the checked-in method maps at test time. Keep the repository layout intact. Run `go test -race ./pkg/acp/...` from the bridge. Promotion requires the [review gates](../../docs/acp_docs/PROTOCOL.md#acp20-compatibility-review), including new typed handlers. Editing a switch or changing a pin cannot add wire semantics.

## ACP22 reproduction

The [measurement record](../../docs/acp_docs/qualification/README.md) distinguishes declarations, method checks, synthetic operation tests, SDK examples and actual vendor trials. Use the [three executable fixture instructions](../../docs/acp_docs/EVIDENCE.md#resume-checks-on-a-linux-development-pc) with a canonical private temporary directory. On macOS use a path without the `/tmp` alias. Keep the Unix socket path short. `out` below must be outside the working tree. Use Go 1.27.5 with the reviewed modules already cached and the current app version embedded. No real account, package installation, external command arguments or network listener other than loopback is needed.

### SDK comparison

```sh
export GOPROXY=off GOMAXPROCS=2
export ANTIGEM_ACP_IRONPARK="$out/dual-agent" ANTIGEM_ACP_CODER="$out/coder-agent"
(
    cd scripts/acp/probe
    for choice in local ironpark coder
    do
        go test -mod=readonly -tags "$choice" -count=1 -json -bench BenchmarkV1Reply -benchtime=10000x . >"$out/$choice.json"
    done
    go build -mod=readonly -o "$ANTIGEM_ACP_IRONPARK" github.com/ironpark/acp-go/examples/dual-agent
    go build -mod=readonly -o "$ANTIGEM_ACP_CODER" github.com/coder/acp-go-sdk/example/agent
)
python3 -B scripts/acp/interop.py --bridge "$ANTIGEM_ACP_TEST_BRIDGE" --ironpark "$ANTIGEM_ACP_IRONPARK" --coder "$ANTIGEM_ACP_CODER"
```

Use only the pinned, unmodified examples. The tests reject the Coder example's edit option. They do not visit any site or open a terminal. `AcpInteroperabilityTest` uses the same two binaries from both JVM clients. The process cases skip explicitly when the example paths are absent. Inspect the XML. The benchmarks measure small decoder functions, not product latency.

### Evidence and stress tests

```sh
(
    cd agy_ide_bridge
    go test -p 1 -tags acpstress -count=1 -json ./... >"$out/go.json"
    go test -race -count=1 -tags acpstress -timeout=12m -json ./pkg/acp -run 'TestBoundedMixedHistory|TestHundredWorkerReturns|TestSlowReaderUnderTerminalFlood|TestBaselineMethodFence|TestHundredReattachmentsDuringApproval' >"$out/pressure.json"
    GOMAXPROCS=1 GOMEMLIMIT=32MiB go test -tags acpstress -count=3 -v ./pkg/acp -run 'TestBoundedMixedHistory|TestSlowReaderUnderTerminalFlood|TestOptionsScale'
)
python3 -B scripts/acp/test_qualification.py
python3 -B scripts/acp/test_study.py
python3 -B scripts/acp/qualification.py --go "$out/go.json"
python3 -B scripts/acp/qualification.py --go "$out/go.json" --show rows >"$out/ledger.jsonl"
python3 -B scripts/acp/qualification.py --show combinations >"$out/routes.jsonl"
python3 -B scripts/acp/record_matrix.py --go "$out/go.json" --go "$out/pressure.json" --protocol "$candidate" --candidate "$registry" "$out/review"
```

Use independently retrieved pinned sources as `candidate` and a private copy of the untrusted public registry snapshot as `registry`. The candidate directory must match the existing lock. Evidence joins reject an incomplete or failed ACP package. Each method row keeps a separate direction and generation assertion, a related test outcome and its unverified whole-operation status. Each definition links to its referring methods when available. Unclassified items and missing proofs stay open. The recorder refuses to overwrite previous evidence. Keep raw test streams private.

### Local resource tests

```sh
python3 -B scripts/acp/idle.py "$before" "$ANTIGEM_ACP_TEST_BRIDGE"
python3 -B scripts/acp/workload.py --bridge "$ANTIGEM_ACP_TEST_BRIDGE" --cycles 100 --seconds 1800 >"$out/soak.jsonl"
python3 -B scripts/acp/workload.py --summary "$out/soak.jsonl"
```

Use the same compiler and flags for the previous trusted bridge and the candidate. The idle check accepts Linux and macOS. The soak uses POSIX ps for KiB and reports numbers only. It alternates v1 and v2 and checks the unmodified local smoke sequence on every cycle. At five checkpoints it requires exactly one direct child of the test bridge. After stopping it requires zero. Readiness includes review, refusal and a successful launch. Schedule time is a minimum, not a latency guarantee. Timing includes local competition. No simulated quantity may be substituted for a physical measurement.

### Closed-copy recovery

Run `python3 -B scripts/acp/rollback.py "$before" "$ANTIGEM_ACP_TEST_BRIDGE"` with a trusted compatible previous bridge and the local candidate. The script creates a disposable home, keeps the original and rollback copies separate, stops the server while the inert example needs a decision and checks the unconfirmed receipt, stale lease and v1-only restart. No existing operator profile is accepted. This does not exercise an installed APK or change the selected release channel.

## ACP23 unsigned review

See the [candidate decision record](../../docs/acp_docs/release/README.md) and [host holds](../../docs/acp_docs/release/OPERATIONS.md). The local scripts have no signing keys, credentials or publication client. They read the existing version selector, source groups, Git submodule pins, dependency and notice files. The inputs describe the source tree and declared dependencies. Resolve each actual artifact separately before authorizing a distribution.

```sh
python3 -B scripts/acp/notice_inventory.py "$HOME/go/pkg/mod" "$out/go-notices.tsv"
python3 -B scripts/acp/release_review.py --record "$out/inputs.json"
python3 -B scripts/acp/release_review.py --compare docs/acp_docs/release/inputs.json
python3 -B -W error -m unittest discover -s scripts/acp -p 'test_*.py'
python3 -B -m unittest discover -s scripts -p 'test_publish_updates.py'
```

Use an empty output directory and the actual, prepared Go module cache for the notice inventory. The inventory reads locally available module license and notice files. A changed source, input, hold policy or target decision invalidates the matching record. Review the difference and preserve the previous evidence separately. Identity of the inputs is independent of release authorization. A successful comparison always retains a distribution hold.

The restart rehearsal now also starts a new isolated bridge with `ANTIGEM_ACP_HOLD` set for every new admission. Both v1 and preview reviews must fail while inspection works. The final unheld restart must keep the old receipt unconfirmed. The script only handles the homes it creates. The operator is responsible for actual host restarts.

### Local evidence browser

`python3 -B scripts/acp/render_review.py "$out/qualification.html"` produces a self-contained report from the reviewed TSVs, unsigned target decisions and completed lifecycle files in the repository. Use a new output path. It embeds no user logs or external resources. Select a dialect, filter the changed catalog entries or expand a target to see the hold. The renderer accepts only withheld, unsigned targets. Run `node --test scripts/acp/test_review.mjs` for the local view transitions and `python3 -B scripts/acp/test_review.py` for source counts, text escaping and external-resource exclusions. These tests require no JavaScript package install.
