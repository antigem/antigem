//go:build unix

package install

import "os"
import "syscall"

func free(path string) uint64 {
	var s syscall.Statfs_t
	if syscall.Statfs(path, &s) != nil {
		return 0
	}
	return uint64(s.Bavail) * uint64(s.Bsize)
}

func lockFile(f *os.File, shared bool) error {
	mode := syscall.LOCK_EX
	if shared {
		mode = syscall.LOCK_SH
	}
	if syscall.Flock(int(f.Fd()), mode|syscall.LOCK_NB) != nil {
		return ErrBusy
	}
	return nil
}
