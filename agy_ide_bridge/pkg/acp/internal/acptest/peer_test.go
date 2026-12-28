package acptest

import (
	"bufio"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"strings"
	"testing"
	"time"
)

func TestBothDialects(t *testing.T) {
	for _, v := range []int{1, 2} {
		t.Run(strconv.Itoa(v), func(t *testing.T) {
			t.Parallel()
			dir := t.TempDir()
			lab := Lab{Root: dir, Now: func() time.Time { return time.Unix(7, 0).UTC() }, Vault: map[string]string{"alias": "synthetic"}}
			if _, err := lab.String("missing"); err == nil {
				t.Fatal("ambient lookup")
			}
			value, _ := lab.String("alias")
			if value != `"synthetic"` {
				t.Fatal("wrong vault")
			}
			client, agent := net.Pipe()
			defer client.Close()
			client.SetDeadline(time.Now().Add(5 * time.Second))
			req := fmt.Sprintf(`{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":%d,"info":{"name":"lab","version":"1"},"capabilities":{}}}`, v)
			res := `{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":2,"info":{"name":"fixture","version":"1"},"capabilities":{"session":{}}}}`
			if v == 1 {
				req = `{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":1,"clientCapabilities":{}}}`
				res = `{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{}}}`
			}
			open := fmt.Sprintf(`{"jsonrpc":"2.0","id":2,"method":"session/new","params":{"cwd":%s,"mcpServers":[]}}`, strconv.Quote(dir))
			created := `{"jsonrpc":"2.0","id":2,"result":{"sessionId":"lab"}}`
			prompt := `{"jsonrpc":"2.0","id":"1","method":"session/prompt","params":{"sessionId":"lab","prompt":[{"type":"text","text":"sample"}]}}`
			question := `{"jsonrpc":"2.0","id":"1","method":"session/request_permission","params":{"sessionId":"lab","title":"Read π","options":[{"optionId":"no","kind":"reject_once","name":"Deny"}]}}`
			if v == 1 {
				question = strings.Replace(question, `"title":"Read π"`, `"toolCall":{"toolCallId":"r","title":"Read π"}`, 1)
			}
			answer := `{"jsonrpc":"2.0","id":"1","result":{"outcome":{"outcome":"selected","optionId":"no"}}}`
			end := []string{`{"jsonrpc":"2.0","id":"1","result":{"stopReason":"end_turn"}}`}
			if v == 2 {
				end = []string{
					`{"jsonrpc":"2.0","id":"1","result":{"messageId":"m"}}`,
					`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"lab","update":{"sessionUpdate":"user_message","messageId":"m","content":[{"type":"text","text":"sample"}]}}}`,
					`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"lab","update":{"sessionUpdate":"state_update","state":"running"}}}`,
					`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"lab","update":{"sessionUpdate":"state_update","state":"idle","stopReason":"end_turn","background":[]}}}`,
				}
			}
			script := []Step{{req, []string{res}, 0}, {open, []string{created}, 0}, {prompt, []string{question}, 1}, {answer, end, 3}}
			done := make(chan error, 1)
			go func() { defer agent.Close(); done <- lab.Run(agent, agent, script) }()
			scan := bufio.NewScanner(client)
			for _, step := range script {
				if _, err := fmt.Fprintln(client, step.Expect); err != nil {
					t.Fatal(err)
				}
				for _, line := range step.Send {
					if !scan.Scan() || scan.Text() != line {
						t.Fatal("unexpected output", scan.Err())
					}
				}
			}
			if err := <-done; err != nil {
				t.Fatal(err)
			}
			if files, err := os.ReadDir(dir); err != nil || len(files) != 0 {
				t.Fatal("unexpected workspace effect", err)
			}
		})
	}
}

func TestRefusesMismatch(t *testing.T) {
	lab := Lab{Root: t.TempDir(), Now: func() time.Time { return time.Unix(7, 0).UTC() }}
	steps := []Step{{Expect: `{"id":1}`}}
	for _, input := range []string{`{"id":"1"}`, `{"id":1,"id":1}`, `{"secret":"fixture"}`} {
		err := lab.Run(strings.NewReader(input), io.Discard, steps)
		if err == nil || strings.Contains(err.Error(), "fixture") || !strings.Contains(err.Error(), "00:00:07") {
			t.Fatal("incorrect error", err)
		}
	}
	if !errors.Is(lab.Run(strings.NewReader(""), io.Discard, steps), io.ErrUnexpectedEOF) {
		t.Fatal("missing input")
	}
}
