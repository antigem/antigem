package acp

import (
	"os"
	"os/exec"
	"unsafe"

	"gemini-server/pkg/procgroup"
	"golang.org/x/sys/windows"
)

// A live PID and taskkill alone cannot reliably supervise descendants on
// Windows. Attach to a kill-on-close job before resuming the initial thread.
type terminalTree struct{ job windows.Handle }

func newTerminalJob() (terminalTree, error) {
	job, err := windows.CreateJobObject(nil, nil)
	if err != nil {
		return terminalTree{}, ErrTerminalHost
	}
	var info windows.JOBOBJECT_EXTENDED_LIMIT_INFORMATION
	info.BasicLimitInformation.LimitFlags = windows.JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
	_, err = windows.SetInformationJobObject(job, windows.JobObjectExtendedLimitInformation, uintptr(unsafe.Pointer(&info)), uint32(unsafe.Sizeof(info)))
	if err != nil {
		windows.CloseHandle(job)
		return terminalTree{}, ErrTerminalHost
	}
	return terminalTree{job}, nil
}
func terminalSupported() bool {
	t, e := newTerminalJob()
	if e != nil {
		return false
	}
	return t.close() == nil
}
func configureTree(cmd *exec.Cmd) (terminalTree, error) {
	procgroup.Setup(cmd)
	cmd.SysProcAttr.CreationFlags |= windows.CREATE_SUSPENDED
	return newTerminalJob()
}
func (t *terminalTree) attach(cmd *exec.Cmd) error {
	pid := uint32(cmd.Process.Pid)
	p, e := windows.OpenProcess(windows.PROCESS_SET_QUOTA|windows.PROCESS_TERMINATE, false, pid)
	if e != nil {
		return ErrTerminalHost
	}
	defer windows.CloseHandle(p)
	if windows.AssignProcessToJobObject(t.job, p) != nil {
		return ErrTerminalHost
	}
	snapshot, e := windows.CreateToolhelp32Snapshot(windows.TH32CS_SNAPTHREAD, 0)
	if e != nil {
		return ErrTerminalHost
	}
	defer windows.CloseHandle(snapshot)
	var entry windows.ThreadEntry32
	entry.Size = uint32(unsafe.Sizeof(entry))
	for e = windows.Thread32First(snapshot, &entry); e == nil; e = windows.Thread32Next(snapshot, &entry) {
		if entry.OwnerProcessID != pid {
			continue
		}
		thread, e := windows.OpenThread(windows.THREAD_SUSPEND_RESUME, false, entry.ThreadID)
		if e != nil {
			return ErrTerminalHost
		}
		defer windows.CloseHandle(thread)
		if previous, e := windows.ResumeThread(thread); e != nil || previous != 1 {
			return ErrTerminalHost
		}
		return nil
	}
	return ErrTerminalHost
}
func (t *terminalTree) kill() error {
	if t.job == 0 {
		return nil
	}
	return windows.TerminateJobObject(t.job, 1)
}
func (t *terminalTree) close() error {
	if t.job == 0 {
		return nil
	}
	e := windows.CloseHandle(t.job)
	t.job = 0
	return e
}
func exitDetails(state *os.ProcessState) terminalExit {
	if state == nil {
		return terminalExit{}
	}
	n := state.ExitCode()
	return terminalExit{ExitCode: &n}
}
