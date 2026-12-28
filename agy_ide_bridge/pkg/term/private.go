package term

import (
	"errors"
	"path/filepath"
)

// PrivateProcess is never entered into the terminal manager, websocket list
// or scrollback. Callers supply a reviewed native executable and complete env.
type PrivateProcess interface{ proc }

func StartPrivate(program string, args []string, cwd string, env []string) (PrivateProcess, error) {
	if !filepath.IsAbs(program) || !filepath.IsAbs(cwd) || env == nil {
		return nil, errors.New("private terminal needs explicit launch settings")
	}
	return startProc(program, args, cwd, env, 100, 28)
}
