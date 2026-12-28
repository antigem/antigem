package acp

import (
	"bytes"
	"encoding/base64"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"image"
	_ "image/gif"
	_ "image/jpeg"
	_ "image/png"
	"mime"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"time"
	"unicode/utf8"
)

var ErrContent = errors.New("unsupported ACP content")

type PromptCaps struct {
	Image     bool `json:"image"`
	Audio     bool `json:"audio"`
	Resources bool `json:"resources"`
}

func promptCapabilities(p Peer) PromptCaps {
	prefix := "promptCapabilities."
	if p.Version == 2 {
		prefix = "session.prompt."
	}
	return PromptCaps{p.Supports(prefix + "image"), p.Supports(prefix + "audio"), p.Supports(prefix + "embeddedContext")}
}

const (
	maxBlock = 1 << 20
	maxMedia = 2 << 20
)

type annotations struct {
	Audience     []string `json:"audience,omitempty"`
	Priority     *float64 `json:"priority,omitzero"`
	LastModified string   `json:"lastModified,omitempty"`
}

func (a *annotations) valid() bool {
	if a == nil {
		return true
	}
	if len(a.Audience) > 2 || a.Priority != nil && (*a.Priority < 0 || *a.Priority > 1) {
		return false
	}
	for i, x := range a.Audience {
		if x != "user" && x != "assistant" || i > 0 && a.Audience[0] == x {
			return false
		}
	}
	if a.LastModified != "" {
		if _, e := time.Parse(time.RFC3339Nano, a.LastModified); e != nil {
			return false
		}
	}
	return true
}

type embedded struct {
	URI  string  `json:"uri"`
	Mime string  `json:"mimeType,omitempty"`
	Text *string `json:"text,omitzero"`
	Blob *string `json:"blob,omitzero"`
}

type promptPart struct {
	Kind        string       `json:"type"`
	Text        *string      `json:"text,omitzero"`
	Mime        string       `json:"mimeType,omitempty"`
	URI         string       `json:"uri,omitempty"`
	Name        string       `json:"name,omitempty"`
	Title       string       `json:"title,omitempty"`
	Description string       `json:"description,omitempty"`
	Size        *int64       `json:"size,omitzero"`
	Data        *string      `json:"data,omitzero"`
	Resource    *embedded    `json:"resource,omitzero"`
	Annotations *annotations `json:"annotations,omitzero"`
}

func (r *run) allowedURI(raw string, link bool, size *int64) bool {
	if len(raw) > 4096 || !authText(raw, 4096) || strings.ContainsAny(raw, "\t\n\r\\") {
		return false
	}
	u, e := url.Parse(raw)
	if e != nil || u.User != nil || u.Scheme == "" {
		return false
	}
	for key := range u.Query() {
		if sensitiveName.MatchString(key) {
			return false
		}
	}
	switch u.Scheme {
	case "https":
		return u.Hostname() != "" && u.Opaque == ""
	case "urn":
		return !link && strings.HasPrefix(u.Opaque, "antigem:")
	case "file":
		if u.Host != "" || u.Opaque != "" || u.Fragment != "" || u.RawQuery != "" {
			return false
		}
		path := u.Path
		if runtime.GOOS == "windows" {
			path = strings.TrimPrefix(path, "/")
		}
		path = filepath.FromSlash(path)
		if protectedFile(path, false) {
			return false
		}
		allowed := within(r.grant.Workspace, path)
		for _, dir := range r.roots() {
			allowed = allowed || within(dir, path)
		}
		if !allowed {
			return false
		}
		real, e := filepath.EvalSymlinks(path)
		if e != nil || real != path {
			return false
		}
		info, e := os.Stat(path)
		if e != nil || !info.Mode().IsRegular() || !plainFile(info, false) || size != nil && info.Size() != *size {
			return false
		}
		// Verify accessibility without reading any bytes or forwarding a path
		// string as a claim that the receiving host has this file.
		f, e := os.Open(path)
		if e != nil {
			return false
		}
		defer f.Close()
		opened, e := f.Stat()
		return e == nil && os.SameFile(info, opened) && safeHandle(f, false)
	default:
		return false
	}
}

func validMedia(kind, contentType string, data []byte) bool {
	if len(data) == 0 {
		return false
	}
	detected := http.DetectContentType(data)
	if kind == "image" {
		if detected != contentType {
			return false
		}
		switch contentType {
		case "image/png", "image/jpeg", "image/gif":
			conf, _, e := image.DecodeConfig(bytes.NewReader(data))
			return e == nil && conf.Width > 0 && conf.Height > 0 && conf.Width <= 8192 && conf.Height <= 8192 && int64(conf.Width)*int64(conf.Height) <= 16<<20
		case "image/webp":
			return len(data) >= 30 && string(data[8:12]) == "WEBP"
		}
	}
	if kind == "audio" {
		switch contentType {
		case "audio/wav", "audio/x-wav", "audio/wave":
			return len(data) >= 44 && string(data[:4]) == "RIFF" && string(data[8:12]) == "WAVE"
		case "audio/ogg", "audio/opus":
			return bytes.HasPrefix(data, []byte("OggS"))
		case "audio/mpeg", "audio/mp3":
			return detected == "audio/mpeg" || len(data) > 4 && data[0] == 255 && data[1]&224 == 224
		case "audio/flac":
			return bytes.HasPrefix(data, []byte("fLaC"))
		case "audio/mp4", "audio/m4a", "audio/x-m4a":
			return len(data) > 12 && string(data[4:8]) == "ftyp"
		case "audio/webm":
			return bytes.HasPrefix(data, []byte{0x1a, 0x45, 0xdf, 0xa3})
		case "audio/aac":
			return len(data) > 7 && data[0] == 255 && data[1]&246 == 240
		}
	}
	return false
}
func decodeMedia(data *string) ([]byte, error) {
	if data == nil || len(*data) > base64.StdEncoding.EncodedLen(maxBlock) || strings.ContainsAny(*data, "\n\r") {
		return nil, ErrContent
	}
	b, e := base64.StdEncoding.Strict().DecodeString(*data)
	if e != nil || len(b) > maxBlock {
		return nil, ErrContent
	}
	return b, nil
}

// Return fresh typed values. A paste cannot smuggle fields like external
// icon sources, transport metadata or a second resource representation.
func (r *run) blocks(raw []jsontext.Value, caps PromptCaps) ([]any, error) {
	if len(raw) > 32 {
		return nil, ErrCapacity
	}
	result := make([]any, 0, len(raw))
	total := 0
	for _, part := range raw {
		var b promptPart
		if len(part) > 2<<20 || !validJSON(part) || json.Unmarshal(part, &b, json.RejectUnknownMembers(true)) != nil ||
			!b.Annotations.valid() || !authText(b.Name, 512) || !authText(b.Title, 512) || !authText(b.Description, 2048) {
			return nil, ErrContent
		}
		linkFields := b.Name != "" || b.Title != "" || b.Description != "" || b.Size != nil
		if b.Kind != "resource_link" && linkFields {
			return nil, ErrContent
		}
		if b.Mime != "" {
			if _, _, e := mime.ParseMediaType(b.Mime); e != nil || len(b.Mime) > 256 {
				return nil, ErrContent
			}
		}
		switch b.Kind {
		case "text":
			if b.Text == nil || len(*b.Text) > maxBlock || b.Data != nil || b.Resource != nil || b.Mime != "" || b.URI != "" {
				return nil, ErrContent
			}
			total += len(*b.Text)
		case "image", "audio":
			if b.Kind == "image" && !caps.Image || b.Kind == "audio" && !caps.Audio || b.Text != nil || b.Resource != nil ||
				b.URI != "" && (b.Kind != "image" || !r.allowedURI(b.URI, false, nil)) {
				return nil, ErrContent
			}
			data, e := decodeMedia(b.Data)
			if e != nil || !validMedia(b.Kind, b.Mime, data) {
				return nil, ErrContent
			}
			total += len(data)
		case "resource_link":
			if b.Data != nil || b.Resource != nil || b.Text != nil || b.Name == "" || b.Size != nil && *b.Size < 0 || !r.allowedURI(b.URI, true, b.Size) {
				return nil, ErrContent
			}
		case "resource":
			x := b.Resource
			if !caps.Resources || b.Data != nil || b.Text != nil || b.URI != "" || b.Mime != "" || x == nil ||
				(x.Text == nil) == (x.Blob == nil) || !r.allowedURI(x.URI, false, nil) {
				return nil, ErrContent
			}
			if x.Mime != "" {
				if _, _, e := mime.ParseMediaType(x.Mime); e != nil || len(x.Mime) > 256 {
					return nil, ErrContent
				}
			}
			if x.Text != nil {
				if len(*x.Text) > maxBlock || !utf8.ValidString(*x.Text) {
					return nil, ErrContent
				}
				total += len(*x.Text)
			} else {
				data, e := decodeMedia(x.Blob)
				if e != nil {
					return nil, ErrContent
				}
				total += len(data)
			}
		default:
			return nil, ErrContent
		}
		if total > maxMedia {
			return nil, ErrCapacity
		}
		result = append(result, b)
	}
	return result, nil
}
