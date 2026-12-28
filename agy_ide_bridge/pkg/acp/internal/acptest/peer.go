// Package acptest supplies offline transcript fixtures. It deliberately has no
// launch command, file service, ambient secrets, or network implementation.
package acptest

import (
	"bufio"
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"io"
	"time"
)

// Lab belongs to one test. Only explicitly named, synthetic values are accessible.
type Lab struct {
	Root  string
	Now   func() time.Time
	Vault map[string]string
}

type Step struct {
	// Expect is an exact JSON object, compared independent of key order.
	Expect string
	// Send contains newline-free frames. Malformed output is intentional in negative tests.
	Send []string
	// Split frames across writes, including through Unicode characters.
	Chunk int
}

func (l Lab) Run(r io.Reader, w io.Writer, steps []Step) error {
	if l.Now == nil || l.Root == "" {
		return fmt.Errorf("unconfigured fixture")
	}
	scanner := bufio.NewScanner(r)
	scanner.Buffer(make([]byte, 1024), 1<<20)
	for i, s := range steps {
		if s.Expect != "" {
			if !scanner.Scan() {
				if err := scanner.Err(); err != nil {
					return err
				}
				return io.ErrUnexpectedEOF
			}
			want, got := jsontext.Value(s.Expect), jsontext.Value(scanner.Bytes()).Clone()
			if want.Format(jsontext.ReorderRawObjects(true)) != nil || got.Format(jsontext.ReorderRawObjects(true)) != nil || !bytes.Equal(want, got) {
				return fmt.Errorf("step %d: unexpected input at %v", i, l.Now())
			}
		}
		for _, frame := range s.Send {
			b := []byte(frame + "\n")
			for len(b) > 0 {
				take := len(b)
				if s.Chunk > 0 {
					take = min(len(b), s.Chunk)
				}
				n, err := w.Write(b[:take])
				if err != nil {
					return err
				}
				if n != take {
					return io.ErrShortWrite
				}
				b = b[take:]
			}
		}
	}
	return nil
}

// Expand only whole fixture slots before framing. No template evaluation.
func (l Lab) String(name string) (string, error) {
	raw, ok := l.Vault[name]
	if !ok {
		return "", fmt.Errorf("absent test slot")
	}
	value, err := json.Marshal(raw)
	return string(value), err
}
