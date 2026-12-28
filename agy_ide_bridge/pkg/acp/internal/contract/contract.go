// Package contract classifies the reviewed baseline wire vocabulary. A known
// method still requires actual negotiated capabilities and local authority.
package contract

type Receiver byte

const (
	Agent Receiver = iota + 1
	Client
	Protocol
)

type Method struct {
	Receiver     Receiver
	Notification bool
}
