//go:build linux && !android

package acp

import (
	"bufio"
	"fmt"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"testing"
	"time"
)

// A real subprocess with a descendant that inherits stdout and ignores TERM.
// The parent can either close stdout, exit immediately, or ignore all shutdown.
func TestFixtureProcess(t *testing.T) {
	mode := os.Getenv("ACP_PROCESS_FIXTURE")
	if mode == "" {
		return
	}
	signal.Ignore(syscall.SIGTERM)
	if mode == "leaf" {
		if os.WriteFile("ready", []byte(strconv.Itoa(os.Getpid())), 0600) != nil {
			os.Exit(4)
		}
		for {
			time.Sleep(time.Second)
		}
	}
	input := bufio.NewReader(os.Stdin)
	if _, err := input.ReadBytes('\n'); err != nil {
		os.Exit(3)
	}
	child := exec.Command(os.Args[0], "-test.run=^TestFixtureProcess$")
	child.Env = []string{"ACP_PROCESS_FIXTURE=leaf"}
	child.Stdout = os.Stdout
	if child.Start() != nil {
		os.Exit(2)
	}
	for i := 0; i < 200; i++ {
		if _, e := os.Stat("ready"); e == nil {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
	fmt.Fprintln(os.Stdout, `{"jsonrpc":"2.0","id":"c1","result":{"protocolVersion":1}}`)
	if mode == "exit" {
		os.Exit(0)
	}
	if mode == "eof" {
		os.Stdout.Close()
		child.Process.Kill()
		child.Wait()
	}
	for {
		time.Sleep(time.Second)
	}
}

func TestProcessTree(t *testing.T) {
	for _, mode := range []string{"exit", "eof", "hang"} {
		t.Run(mode, func(t *testing.T) {
			l := host(t)
			l.spec.Args = []string{"-test.run=^TestFixtureProcess$"}
			l.spec.Env["ACP_PROCESS_FIXTURE"] = mode
			review, e := l.m.Review(l.a, "job", l.spec)
			if e != nil {
				t.Fatal(e)
			}
			b, _, e := l.m.Start(t.Context(), l.a, review.ID, true)
			if mode == "hang" {
				if e != nil {
					t.Fatal(e)
				}
				if e = l.m.Stop(t.Context(), b, l.a.Actor); e != nil {
					t.Fatal(e)
				}
			} else if e != nil && e != ErrStale && e != ErrClosed {
				t.Fatal(e)
			}
			deadline := time.Now().Add(5 * time.Second)
			for {
				l.m.mu.Lock()
				n := len(l.m.jobs)
				l.m.mu.Unlock()
				if n == 0 {
					break
				}
				if time.Now().After(deadline) {
					t.Fatal("job not retired")
				}
				time.Sleep(10 * time.Millisecond)
			}
			raw, e := os.ReadFile(filepath.Join(l.spec.Workspace, "ready"))
			if e != nil {
				t.Fatal(e)
			}
			pid, e := strconv.Atoi(string(raw))
			if e != nil {
				t.Fatal(e)
			}
			for {
				status, e := os.ReadFile(fmt.Sprintf("/proc/%d/status", pid))
				if os.IsNotExist(e) || strings.Contains(string(status), "State:\tZ") {
					break
				}
				if time.Now().After(deadline) {
					t.Fatal("running descendant retained")
				}
				time.Sleep(10 * time.Millisecond)
			}
		})
	}
}
