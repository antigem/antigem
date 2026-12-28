package install

import "os"
import "golang.org/x/sys/windows"

func free(path string) uint64 {
	name, err := windows.UTF16PtrFromString(path)
	var size uint64
	if err != nil || windows.GetDiskFreeSpaceEx(name, &size, nil, nil) != nil {
		return 0
	}
	return size
}

func lockFile(f *os.File, shared bool) error {
	flags := uint32(windows.LOCKFILE_FAIL_IMMEDIATELY)
	if !shared {
		flags |= windows.LOCKFILE_EXCLUSIVE_LOCK
	}
	if windows.LockFileEx(windows.Handle(f.Fd()), flags, 0, 1, 0, &windows.Overlapped{}) != nil {
		return ErrBusy
	}
	return nil
}
