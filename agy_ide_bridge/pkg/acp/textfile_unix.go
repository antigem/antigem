//go:build unix

package acp

import (
	"errors"
	"fmt"
	"os"
	"syscall"

	"golang.org/x/sys/unix"
)

const readGuard = syscall.O_NOFOLLOW | syscall.O_NONBLOCK

func rootMark(root workspaceRoot) (string, error) {
	info, ok := root.identity.Sys().(*syscall.Stat_t)
	if !ok {
		return "", ErrFileScope
	}
	return fmt.Sprintf("%d-%d", info.Dev, info.Ino), nil
}

func plainDirectory(info os.FileInfo) bool { return info.IsDir() && info.Mode()&os.ModeSymlink == 0 }

func plainFile(info os.FileInfo, write bool) bool {
	st, ok := info.Sys().(*syscall.Stat_t)
	if !ok || st.Nlink != 1 {
		return false
	}
	if write && (int(st.Uid) != os.Geteuid() || info.Mode().Perm()&0200 == 0) {
		return false
	}
	return true
}

func safeHandle(f *os.File, write bool) bool {
	if !write {
		return true
	}
	// Replacing an inode with extended attributes can silently discard an
	// ACL, quarantine marker or security label. Defer uncertain metadata
	// to the operator's editor.
	n, e := unix.Flistxattr(int(f.Fd()), nil)
	return n == 0 && e == nil || errors.Is(e, unix.ENOTSUP)
}
func sameOwner(before os.FileInfo, f *os.File) bool {
	fi, e := f.Stat()
	if e != nil {
		return false
	}
	old, ok := before.Sys().(*syscall.Stat_t)
	current, isNative := fi.Sys().(*syscall.Stat_t)
	return ok && isNative && old.Uid == current.Uid && old.Gid == current.Gid && fi.Mode().Perm() == before.Mode().Perm()
}
func lockTextFile(f *os.File) bool {
	return syscall.Flock(int(f.Fd()), syscall.LOCK_EX|syscall.LOCK_NB) == nil
}
func replaceFile(dir *os.Root, from, to string) error { return dir.Rename(from, to) }
func syncFolder(path string) error {
	f, e := os.Open(path)
	if e != nil {
		return ErrStorage
	}
	defer f.Close()
	return f.Sync()
}
