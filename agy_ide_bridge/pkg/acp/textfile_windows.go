package acp

import (
	"fmt"
	"os"
	"path/filepath"
	"syscall"
	"unsafe"

	"golang.org/x/sys/windows"
)

const readGuard = 0

func rootMark(root workspaceRoot) (string, error) {
	f, e := os.Open(root.path)
	if e != nil {
		return "", ErrFileScope
	}
	defer f.Close()
	fi, e := f.Stat()
	var info windows.ByHandleFileInformation
	if e != nil || !os.SameFile(fi, root.identity) || windows.GetFileInformationByHandle(windows.Handle(f.Fd()), &info) != nil {
		return "", ErrFileScope
	}
	return fmt.Sprintf("%d-%d-%d", info.VolumeSerialNumber, info.FileIndexHigh, info.FileIndexLow), nil
}

func plainDirectory(info os.FileInfo) bool {
	s, ok := info.Sys().(*syscall.Win32FileAttributeData)
	return ok && s.FileAttributes&windows.FILE_ATTRIBUTE_REPARSE_POINT == 0
}
func plainFile(info os.FileInfo, write bool) bool {
	return plainDirectory(info) && (!write || info.Mode().Perm()&0200 != 0)
}
func safeHandle(f *os.File, write bool) bool {
	var info windows.ByHandleFileInformation
	return windows.GetFileInformationByHandle(windows.Handle(f.Fd()), &info) == nil && info.NumberOfLinks == 1 &&
		info.FileAttributes&windows.FILE_ATTRIBUTE_REPARSE_POINT == 0
}
func sameOwner(before os.FileInfo, f *os.File) bool { return safeHandle(f, true) }
func lockTextFile(f *os.File) bool {
	return windows.LockFileEx(windows.Handle(f.Fd()), windows.LOCKFILE_EXCLUSIVE_LOCK|windows.LOCKFILE_FAIL_IMMEDIATELY, 0, 1, 0, &windows.Overlapped{}) == nil
}

// ReplaceFile preserves the replaced file's discretionary ACL. Never fall
// back to a delete and recreate or ignore ACL merge errors.
func replaceFile(dir *os.Root, from, to string) error {
	src, e := windows.UTF16PtrFromString(filepath.Join(dir.Name(), from))
	if e != nil {
		return ErrFileScope
	}
	dst, e := windows.UTF16PtrFromString(filepath.Join(dir.Name(), to))
	if e != nil {
		return ErrFileScope
	}
	proc := windows.NewLazySystemDLL("kernel32.dll").NewProc("ReplaceFileW")
	ok, _, err := proc.Call(uintptr(unsafe.Pointer(dst)), uintptr(unsafe.Pointer(src)), 0, 0, 0, 0)
	if ok == 0 {
		return err
	}
	return nil
}
func syncFolder(path string) error { return nil }
