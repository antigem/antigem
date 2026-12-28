package install

import (
	"context"
	"encoding/base64"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"slices"
	"strings"
	"time"

	"gemini-server/pkg/procgroup"
)

var (
	nodeSpec   = regexp.MustCompile(`^((?:@[A-Za-z0-9][A-Za-z0-9._-]*/)?[A-Za-z0-9][A-Za-z0-9._-]*)@([0-9][A-Za-z0-9.-]+)$`)
	pythonSpec = regexp.MustCompile(`^([A-Za-z0-9][A-Za-z0-9._-]*(?:\[[a-zA-Z0-9._,-]+\])?)(?:==|@)([0-9][A-Za-z0-9.-]+)$`)
	entryName  = regexp.MustCompile(`^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}$`)
)

type runner func(ctx context.Context, dir string, env []string, program string, args []string) error

func runLocal(ctx context.Context, dir string, env []string, program string, args []string) error {
	ctx, end := context.WithTimeout(ctx, 8*time.Minute)
	defer end()
	cmd := exec.CommandContext(ctx, program, args...)
	cmd.Dir = dir
	cmd.Env = env
	procgroup.Setup(cmd)
	cmd.Cancel = func() error { procgroup.Terminate(cmd.Process.Pid, true); return nil }
	cmd.WaitDelay = 3 * time.Second
	// stdout and stderr are intentionally discarded. Package managers may
	// include URLs, identity, credentials or package-controlled text.
	if e := cmd.Run(); e != nil {
		return ErrRuntime
	}
	return nil
}

func parts(source Source) (string, string, error) {
	var match []string
	if source.Kind == "npx" {
		match = nodeSpec.FindStringSubmatch(source.Package)
	}
	if source.Kind == "uvx" {
		match = pythonSpec.FindStringSubmatch(source.Package)
	}
	if len(source.Package) > 512 || len(match) != 3 || match[2] != source.Version {
		return "", "", ErrPolicy
	}
	return match[1], match[2], nil
}

func (p *Plan) packages(ctx context.Context, q Request) error {
	if _, _, e := parts(p.Source); e != nil {
		return e
	}
	if p.Entry != "" && !entryName.MatchString(p.Entry) {
		return ErrUnsafe
	}
	group := []string{q.Manager, q.Runtime}
	defaults := []string{"npm", "node"}
	if p.Source.Kind == "uvx" {
		defaults = []string{"uv", "python3"}
	}
	for i, name := range group {
		if name == "" {
			name = defaults[i]
		}
		program, e := locate(ctx, name)
		if e != nil {
			return ErrRuntime
		}
		if i == 0 {
			p.Manager = program
		} else {
			p.Runtime = program
		}
	}
	if runtime.GOOS == "windows" && (!strings.HasSuffix(strings.ToLower(p.Runtime.Path), ".exe") ||
		!strings.HasSuffix(strings.ToLower(p.Manager.Path), ".exe") && !strings.HasSuffix(p.Manager.Path, "npm-cli.js")) {
		return ErrPolicy
	}
	return nil
}

func (v Version) execute(ctx context.Context, run runner, build, dir string, command string, args ...string) error {
	if v.Manager == nil || v.Runtime == nil || !verifiedFile(ctx, v.Manager.Path, v.Manager.Digest) || !verifiedFile(ctx, v.Runtime.Path, v.Runtime.Digest) {
		return ErrIntegrity
	}
	home := filepath.Join(build, "resolver")
	for _, name := range []string{"tmp", "cache", "config"} {
		folder := filepath.Join(home, name)
		if os.MkdirAll(folder, 0700) != nil {
			return ErrSpace
		}
		if resolved, e := filepath.EvalSymlinks(folder); e != nil || resolved != folder {
			return ErrUnsafe
		}
	}
	search := strings.Join([]string{filepath.Dir(v.Runtime.Path), filepath.Dir(v.Manager.Path)}, string(os.PathListSeparator))
	env := []string{"HOME=" + home, "USERPROFILE=" + home, "PATH=" + search, "XDG_CONFIG_HOME=" + filepath.Join(home, "config"),
		"XDG_CACHE_HOME=" + filepath.Join(home, "cache"), "TMPDIR=" + filepath.Join(home, "tmp"), "TEMP=" + filepath.Join(home, "tmp"),
		"TMP=" + filepath.Join(home, "tmp"), "CI=1", "NO_COLOR=1"}
	if runtime.GOOS == "windows" {
		env = append(env, "SystemRoot="+os.Getenv("SystemRoot"))
	}
	program := v.Manager.Path
	switch v.Source.Kind {
	case "npx":
		config := filepath.Join(home, "user")
		global := filepath.Join(home, "global")
		if os.WriteFile(config, nil, 0600) != nil || os.WriteFile(global, nil, 0600) != nil {
			return ErrSpace
		}
		args = append([]string{command}, args...)
		args = append(args, "--prefix", dir, "--ignore-scripts", "--no-bin-links", "--no-fund", "--no-audit", "--no-update-notifier",
			"--registry=https://registry.npmjs.org/", "--cache", filepath.Join(home, "cache"), "--userconfig", config, "--globalconfig", global)
		if strings.HasSuffix(v.Manager.Path, ".js") {
			args = append([]string{program}, args...)
			program = v.Runtime.Path
		}
	case "uvx":
		args = append([]string{"pip", command, "--no-config", "--no-python-downloads", "--python", v.Runtime.Path,
			"--no-build", "--only-binary", ":all:", "--index-url", "https://pypi.org/simple", "--cache-dir", filepath.Join(home, "cache")}, args...)
	default:
		return ErrPolicy
	}
	return run(ctx, dir, env, program, args)
}

func limitedData(file string, n int64) ([]byte, error) {
	info, e := os.Lstat(file)
	if e != nil || !info.Mode().IsRegular() || info.Size() > n || info.Size() == 0 {
		return nil, ErrIntegrity
	}
	return os.ReadFile(file)
}

func (v *Version) lockDependencies(ctx context.Context, run runner, dir string) error {
	name, version, e := parts(v.Source)
	if e != nil {
		return e
	}
	workspace := filepath.Join(dir, "resolve")
	if os.RemoveAll(workspace) != nil || os.Mkdir(workspace, 0700) != nil {
		return ErrSpace
	}
	var lock []byte
	if v.Source.Kind == "npx" {
		config, _ := json.Marshal(map[string]any{"name": "antigem-private", "private": true, "version": "1.0.0", "dependencies": map[string]string{name: version}})
		if os.WriteFile(filepath.Join(workspace, "package.json"), config, 0600) != nil {
			return ErrSpace
		}
		if err := v.execute(ctx, run, dir, workspace, "install", "--package-lock-only", "--save-exact"); err != nil {
			return err
		}
		lock, e = limitedData(filepath.Join(workspace, "package-lock.json"), 16<<20)
		if e == nil {
			v.Packages, e = validateNPM(lock, name, version)
		}
	} else {
		if os.WriteFile(filepath.Join(workspace, "requirements.in"), []byte(name+"=="+version+"\n"), 0600) != nil {
			return ErrSpace
		}
		if err := v.execute(ctx, run, dir, workspace, "compile", "--generate-hashes", "--no-header", "--no-annotate",
			"-o", "requirements.txt", "requirements.in"); err != nil {
			return err
		}
		lock, e = limitedData(filepath.Join(workspace, "requirements.txt"), 16<<20)
		if e == nil {
			v.Packages, e = validatePip(lock, name, version)
		}
	}
	if e != nil {
		return ErrIntegrity
	}
	v.Lock = hexSum(lock)
	return nil
}

func validateNPM(lock []byte, name, version string) (int, error) {
	var data struct {
		Lock     int `json:"lockfileVersion"`
		Packages map[string]struct {
			Resolved  string `json:"resolved"`
			Integrity string `json:"integrity"`
			Version   string `json:"version"`
			Link      bool   `json:"link"`
			Install   bool   `json:"hasInstallScript"`
		} `json:"packages"`
	}
	if json.Unmarshal(lock, &data) != nil || data.Lock < 2 || len(data.Packages) > 10000 || data.Packages["node_modules/"+name].Version != version {
		return 0, ErrIntegrity
	}
	for path, p := range data.Packages {
		if path == "" {
			continue
		}
		if _, e := relative(path); e != nil || !strings.HasPrefix(path, "node_modules/") || p.Link || p.Install {
			return 0, ErrPolicy
		}
		u, e := url.Parse(p.Resolved)
		if e != nil || !publicURL(u) || u.Host != "registry.npmjs.org" || u.RawQuery != "" || !strings.HasPrefix(p.Integrity, "sha512-") {
			return 0, ErrIntegrity
		}
		hash, e := base64.StdEncoding.DecodeString(strings.TrimPrefix(p.Integrity, "sha512-"))
		if e != nil || len(hash) != 64 {
			return 0, ErrIntegrity
		}
	}
	return len(data.Packages) - 1, nil
}

func validatePip(lock []byte, name, version string) (int, error) {
	normalize := func(s string) string {
		return strings.ToLower(strings.NewReplacer("_", "-", ".", "-").Replace(strings.Split(s, "[")[0]))
	}
	count := 0
	main := false
	text := strings.ReplaceAll(strings.ReplaceAll(string(lock), "\r\n", "\n"), "\\\n", " ")
	seen := map[string]bool{}
	for _, line := range strings.Split(text, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		words := strings.Fields(line)
		m := pythonSpec.FindStringSubmatch(words[0])
		if len(m) != 3 || len(words) < 2 || !strings.Contains(words[0], "==") || seen[normalize(m[1])] {
			return 0, ErrIntegrity
		}
		seen[normalize(m[1])] = true
		if normalize(m[1]) == normalize(name) && m[2] == version {
			main = true
		}
		for _, h := range words[1:] {
			if !strings.HasPrefix(h, "--hash=sha256:") || !validHash(strings.TrimPrefix(h, "--hash=sha256:")) {
				return 0, ErrIntegrity
			}
		}
		count++
	}
	if !main || count > 10000 {
		return 0, ErrIntegrity
	}
	return count, nil
}

func (v *Version) stageDependencies(ctx context.Context, run runner, dir string) error {
	name, version, e := parts(v.Source)
	if e != nil {
		return e
	}
	file := "package-lock.json"
	if v.Source.Kind == "uvx" {
		file = "requirements.txt"
	}
	lock, e := limitedData(filepath.Join(dir, "resolve", file), 16<<20)
	if e != nil || hexSum(lock) != v.Lock {
		return ErrIntegrity
	}
	lockPath := filepath.Join(v.Destination, file)
	if os.WriteFile(lockPath, lock, 0600) != nil {
		return ErrSpace
	}
	if v.Source.Kind == "npx" {
		if _, e := validateNPM(lock, name, version); e != nil {
			return e
		}
		config, _ := json.Marshal(map[string]any{"name": "antigem-private", "private": true, "version": "1.0.0", "dependencies": map[string]string{name: version}})
		if os.WriteFile(filepath.Join(v.Destination, "package.json"), config, 0600) != nil {
			return ErrSpace
		}
		if e := v.execute(ctx, run, dir, v.Destination, "ci", "--prefer-offline"); e != nil {
			return e
		}
		manifest, e := limitedData(filepath.Join(v.Destination, "node_modules", name, "package.json"), 2<<20)
		if e != nil {
			return e
		}
		var pkg struct {
			Name    string         `json:"name"`
			Version string         `json:"version"`
			Bin     jsontext.Value `json:"bin"`
		}
		if json.Unmarshal(manifest, &pkg) != nil || pkg.Version != version || pkg.Name != name {
			return ErrIntegrity
		}
		var bin string
		if pkg.Bin.Kind() == '"' {
			if json.Unmarshal(pkg.Bin, &bin) != nil {
				return ErrRuntime
			}
		} else {
			var choices map[string]string
			if json.Unmarshal(pkg.Bin, &choices) != nil {
				return ErrRuntime
			}
			if v.Entry != "" {
				bin = choices[v.Entry]
			} else if len(choices) == 1 {
				for _, path := range choices {
					bin = path
				}
			} else {
				bin = choices[filepath.Base(name)]
			}
		}
		relativeBin, err := relative(bin)
		if err != nil {
			return ErrRuntime
		}
		v.EntryPath = "node_modules/" + name + "/" + relativeBin
		v.Prefix = []string{filepath.Join(v.Destination, filepath.FromSlash(v.EntryPath))}
	} else {
		if _, e := validatePip(lock, name, version); e != nil {
			return e
		}
		if e := v.execute(ctx, run, dir, v.Destination, "install", "--target", v.Destination, "--require-hashes",
			"--link-mode", "copy", "-r", lockPath); e != nil {
			return e
		}
		if err := v.pythonLauncher(name, version); err != nil {
			return err
		}
	}
	if !verifiedFile(ctx, lockPath, v.Lock) {
		return ErrIntegrity
	}
	if _, e = limitedData(v.Prefix[len(v.Prefix)-1], 32<<20); e != nil {
		return e
	}
	v.Program = v.Runtime.Path
	return nil
}

// Execute only the selected wheel's declared console entry point. No
// activation shell, embedded absolute venv path or OS-specific script shim.
// The generated launcher is constant. Package metadata stays in a data file.
const pythonRunner = `from importlib.metadata import Distribution
import json
from pathlib import Path
import sys

root = Path(__file__).resolve().parent
settings = json.loads((root / ".antigem-entry.json").read_text(encoding="utf-8"))
package = Distribution.at(root / settings["distribution"])
entry, = (item for item in package.entry_points
          if item.group == "console_scripts" and item.name == settings["entry"])
sys.path.insert(0, str(root))
sys.argv[0] = entry.name
sys.exit(entry.load()())
`

func (v *Version) pythonLauncher(name, version string) error {
	files, err := os.ReadDir(v.Destination)
	if err != nil {
		return ErrRuntime
	}
	canonical := func(s string) string { return strings.ToLower(strings.NewReplacer("_", "-", ".", "-").Replace(s)) }
	name = strings.Split(name, "[")[0]
	var found string
	var options []string
	for _, f := range files {
		if !f.IsDir() || !strings.HasSuffix(f.Name(), ".dist-info") {
			continue
		}
		dir := filepath.Join(v.Destination, f.Name())
		metadata, e := limitedData(filepath.Join(dir, "METADATA"), 8<<20)
		if e != nil {
			return ErrIntegrity
		}
		pkg, rel := "", ""
		for _, line := range strings.Split(string(metadata), "\n") {
			if strings.TrimSpace(line) == "" {
				break
			}
			if strings.HasPrefix(line, "Name:") {
				pkg = strings.TrimSpace(line[len("Name:"):])
			}
			if strings.HasPrefix(line, "Version:") {
				rel = strings.TrimSpace(line[len("Version:"):])
			}
		}
		if canonical(pkg) != canonical(name) {
			continue
		}
		if found != "" || rel != version {
			return ErrIntegrity
		}
		found = f.Name()
		raw, e := limitedData(filepath.Join(dir, "entry_points.txt"), 1<<20)
		if e != nil {
			return ErrRuntime
		}
		console := false
		for _, line := range strings.Split(string(raw), "\n") {
			line = strings.TrimSpace(line)
			if strings.HasPrefix(line, "[") {
				console = line == "[console_scripts]"
				continue
			}
			if !console || line == "" || strings.HasPrefix(line, "#") {
				continue
			}
			key, _, ok := strings.Cut(line, "=")
			key = strings.TrimSpace(key)
			if !ok || !entryName.MatchString(key) || slices.Contains(options, key) {
				return ErrRuntime
			}
			options = append(options, key)
		}
	}
	if v.Entry == "" {
		if slices.Contains(options, name) {
			v.Entry = name
		} else if len(options) == 1 {
			v.Entry = options[0]
		}
	}
	if found == "" || !slices.Contains(options, v.Entry) {
		return ErrRuntime
	}
	conf, err := json.Marshal(map[string]string{"distribution": found, "entry": v.Entry})
	if err != nil {
		return ErrRuntime
	}
	v.EntryPath = ".antigem-agent.py"
	for key, data := range map[string][]byte{v.EntryPath: []byte(pythonRunner), ".antigem-entry.json": conf} {
		out, e := os.OpenFile(filepath.Join(v.Destination, key), os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
		if e != nil {
			return ErrUnsafe
		}
		_, err := out.Write(data)
		if e = out.Close(); err != nil || e != nil {
			return ErrSpace
		}
	}
	v.Prefix = []string{"-I", "-B", "-S", filepath.Join(v.Destination, v.EntryPath)}
	return nil
}
