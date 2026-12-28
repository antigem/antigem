//go:build unix

package acp

import (
	"errors"
	"gemini-server/pkg/procgroup"
	"golang.org/x/sys/unix"
	"os"
	"os/exec"
	"syscall"
)

type terminalTree struct{ pid int }

func terminalSupported() bool { return true }
func configureTree(cmd *exec.Cmd) (terminalTree, error) {
	procgroup.Setup(cmd)
	return terminalTree{}, nil
}
func (t *terminalTree) attach(cmd *exec.Cmd) error {
	t.pid = cmd.Process.Pid
	return nil
}
func (t *terminalTree) kill() error {
	if t.pid == 0 {
		return nil
	}
	e := syscall.Kill(-t.pid, syscall.SIGKILL)
	if errors.Is(e, syscall.ESRCH) {
		return nil
	}
	return e
}
func (t *terminalTree) close() error {
	err := t.kill()
	t.pid = 0
	return err
}
func exitDetails(state *os.ProcessState) terminalExit {
	if state == nil {
		return terminalExit{}
	}
	if status, ok := state.Sys().(syscall.WaitStatus); ok && status.Signaled() {
		name := unix.SignalName(status.Signal())
		if name == "" {
			name = status.Signal().String()
		}
		return terminalExit{Signal: &name}
	}
	n := state.ExitCode()
	return terminalExit{ExitCode: &n}
}
