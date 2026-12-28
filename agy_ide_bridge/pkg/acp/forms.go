package acp

import (
	"bytes"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"math"
	"net/mail"
	"net/url"
	"regexp"
	"slices"
	"time"
	"unicode/utf8"
)

var ErrInvalidForm = errors.New("invalid ACP form")
var privateField = regexp.MustCompile(`(?i)(api[ _-]?key|password|passphrase|passcode|access[ _-]?token|refresh[ _-]?token|auth[ _-]?token|private[ _-]?key|recovery[ _-]?code|one[ _-]?time[ _-]?(code|password)|credit[ _-]?card|card[ _-]?(number|code)|security[ _-]?code|secret|(^|[^a-z])(token|otp|cvv|cvc|pin)([^a-z]|$))`)

type FormChoice struct {
	Value       string `json:"const"`
	Title       string `json:"title"`
	Description string `json:"description,omitempty"`
}

type FormField struct {
	Key         string         `json:"key"`
	Type        string         `json:"type"`
	Title       string         `json:"title,omitempty"`
	Description string         `json:"description,omitempty"`
	Required    bool           `json:"required"`
	MinLength   *int           `json:"minLength,omitzero"`
	MaxLength   *int           `json:"maxLength,omitzero"`
	MinItems    *int           `json:"minItems,omitzero"`
	MaxItems    *int           `json:"maxItems,omitzero"`
	Minimum     *float64       `json:"minimum,omitzero"`
	Maximum     *float64       `json:"maximum,omitzero"`
	Format      string         `json:"format,omitempty"`
	Pattern     string         `json:"pattern,omitempty"`
	Default     jsontext.Value `json:"default,omitzero"`
	Choices     []FormChoice   `json:"choices,omitempty"`
	re          *regexp.Regexp
}

type Form struct {
	Title       string      `json:"title,omitempty"`
	Description string      `json:"description,omitempty"`
	Fields      []FormField `json:"fields"`
}

func choiceList(plain, named jsontext.Value) ([]FormChoice, error) {
	if plain == nil && named == nil {
		return nil, nil
	}
	if plain != nil && named != nil {
		return nil, ErrInvalidForm
	}
	var opts []FormChoice
	if plain != nil {
		var data []string
		if plain.Kind() != '[' || json.Unmarshal(plain, &data) != nil {
			return nil, ErrInvalidForm
		}
		for _, v := range data {
			opts = append(opts, FormChoice{Value: v, Title: v})
		}
	} else if named.Kind() != '[' || json.Unmarshal(named, &opts) != nil {
		return nil, ErrInvalidForm
	}
	if len(opts) < 1 || len(opts) > 512 {
		return nil, ErrInvalidForm
	}
	seen := map[string]bool{}
	for _, v := range opts {
		if !authText(v.Value, 2048) || v.Title == "" || !authText(v.Title, 2048) || !authText(v.Description, 2048) || seen[v.Value] {
			return nil, ErrInvalidForm
		}
		seen[v.Value] = true
	}
	return opts, nil
}

func parseField(name string, raw jsontext.Value, required bool, version int) (FormField, error) {
	var field FormField
	if raw.Kind() != '{' || json.Unmarshal(raw, &field) != nil {
		return field, ErrInvalidForm
	}
	field.Key = name
	field.Required = required
	if !validID(name) || !authText(field.Title, 256) || !authText(field.Description, 2048) {
		return field, ErrInvalidForm
	}
	if privateField.MatchString(name + " " + field.Title + " " + field.Description) {
		return field, ErrDenied
	}
	var shape struct {
		Enum    jsontext.Value `json:"enum"`
		One     jsontext.Value `json:"oneOf"`
		Items   jsontext.Value `json:"items"`
		Choices jsontext.Value `json:"choices"`
	}
	if json.Unmarshal(raw, &shape) != nil || shape.Choices != nil {
		return field, ErrInvalidForm
	}
	if field.Type != "string" && (shape.Enum != nil || shape.One != nil || field.Pattern != "" || field.Format != "" || field.MaxLength != nil || field.MinLength != nil) {
		return field, ErrInvalidForm
	}
	if field.Type != "array" && (shape.Items != nil || field.MinItems != nil || field.MaxItems != nil) {
		return field, ErrInvalidForm
	}
	if field.Type != "number" && field.Type != "integer" && (field.Minimum != nil || field.Maximum != nil) {
		return field, ErrInvalidForm
	}
	var err error
	switch field.Type {
	case "string":
		if field.MinLength != nil && (*field.MinLength < 0 || *field.MinLength > 65536) ||
			field.MaxLength != nil && (*field.MaxLength < 0 || field.MinLength != nil && *field.MaxLength < *field.MinLength) {
			return field, ErrInvalidForm
		}
		switch field.Format {
		case "", "email", "uri", "date", "date-time":
		default:
			return field, ErrInvalidForm
		}
		if field.Pattern != "" {
			if version != 1 || len(field.Pattern) > 512 {
				return field, ErrInvalidForm
			}
			field.re, err = regexp.Compile(field.Pattern)
			if err != nil {
				return field, ErrInvalidForm
			}
		}
		field.Choices, err = choiceList(shape.Enum, shape.One)
	case "number", "integer":
		if field.Minimum != nil && field.Maximum != nil && *field.Minimum > *field.Maximum {
			return field, ErrInvalidForm
		}
	case "boolean":
	case "array":
		var items struct {
			Enum jsontext.Value `json:"enum"`
			Any  jsontext.Value `json:"anyOf"`
			Type string         `json:"type"`
		}
		if shape.Items.Kind() != '{' || json.Unmarshal(shape.Items, &items) != nil || items.Type != "" && items.Type != "string" {
			return field, ErrInvalidForm
		}
		field.Choices, err = choiceList(items.Enum, items.Any)
		if len(field.Choices) == 0 || field.MinItems != nil && (*field.MinItems < 0 || *field.MinItems > len(field.Choices)) ||
			field.MaxItems != nil && (*field.MaxItems < 0 || field.MinItems != nil && *field.MaxItems < *field.MinItems) {
			return field, ErrInvalidForm
		}
	default:
		return field, ErrInvalidForm
	}
	if err != nil {
		return field, err
	}
	if field.Default != nil && !field.valid(field.Default) {
		return field, ErrInvalidForm
	}
	return field, nil
}

func parseForm(raw jsontext.Value, version int) (Form, error) {
	var data struct {
		Type        string         `json:"type"`
		Title       string         `json:"title"`
		Description string         `json:"description"`
		Required    []string       `json:"required"`
		Properties  jsontext.Value `json:"properties"`
	}
	if len(raw) > 128<<10 || raw.Kind() != '{' || !validJSON(raw) || json.Unmarshal(raw, &data) != nil ||
		(data.Type != "object" && (data.Type != "" || version != 1)) || !authText(data.Title, 512) || !authText(data.Description, 2048) {
		return Form{}, ErrInvalidForm
	}
	if privateField.MatchString(data.Title + " " + data.Description) {
		return Form{}, ErrDenied
	}
	out := Form{Title: data.Title, Description: data.Description}
	needed := map[string]bool{}
	for _, key := range data.Required {
		if needed[key] {
			return Form{}, ErrInvalidForm
		}
		needed[key] = true
	}
	if data.Properties == nil && version == 1 {
		data.Properties = encode(struct{}{})
	}
	if data.Properties.Kind() != '{' {
		return Form{}, ErrInvalidForm
	}
	d := jsontext.NewDecoder(bytes.NewReader(data.Properties))
	if _, e := d.ReadToken(); e != nil {
		return Form{}, ErrInvalidForm
	}
	for count := 0; d.PeekKind() != '}'; count++ {
		if count >= 64 {
			return Form{}, ErrInvalidForm
		}
		key, e := d.ReadToken()
		if e != nil {
			return Form{}, ErrInvalidForm
		}
		name := key.String()
		value, e := d.ReadValue()
		if e != nil {
			return Form{}, ErrInvalidForm
		}
		f, e := parseField(name, value, needed[name], version)
		if e == ErrDenied {
			return Form{}, e
		}
		if e != nil {
			if needed[name] || f.Type == "string" || f.Type == "array" || f.Type == "number" || f.Type == "boolean" || f.Type == "integer" {
				return Form{}, ErrInvalidForm
			}
			continue
		}
		delete(needed, name)
		out.Fields = append(out.Fields, f)
	}
	if len(needed) > 0 {
		return Form{}, ErrInvalidForm
	}
	return out, nil
}

func (f FormField) valid(raw jsontext.Value) bool {
	if len(raw) == 0 || len(raw) > 65536 {
		return false
	}
	has := func(s string) bool {
		return slices.ContainsFunc(f.Choices, func(c FormChoice) bool { return c.Value == s })
	}
	switch f.Type {
	case "string":
		var s string
		if raw.Kind() != '"' || json.Unmarshal(raw, &s) != nil || !authText(s, 65536) || secretPattern.MatchString(s) {
			return false
		}
		length := utf8.RuneCountInString(s)
		if f.MinLength != nil && length < *f.MinLength || f.MaxLength != nil && length > *f.MaxLength || f.re != nil && !f.re.MatchString(s) ||
			len(f.Choices) > 0 && !has(s) {
			return false
		}
		switch f.Format {
		case "email":
			a, e := mail.ParseAddress(s)
			return e == nil && a.Address == s
		case "uri":
			u, e := url.Parse(s)
			return e == nil && u.Scheme != "" && u.User == nil
		case "date":
			_, e := time.Parse(time.DateOnly, s)
			return e == nil
		case "date-time":
			_, e := time.Parse(time.RFC3339Nano, s)
			return e == nil
		}
		return true
	case "boolean":
		return raw.Kind() == 't' || raw.Kind() == 'f'
	case "number", "integer":
		var value float64
		if raw.Kind() != '0' || json.Unmarshal(raw, &value) != nil || math.IsInf(value, 0) || math.IsNaN(value) {
			return false
		}
		if f.Type == "integer" && (math.Trunc(value) != value || math.Abs(value) > 9007199254740991) {
			return false
		}
		return (f.Minimum == nil || value >= *f.Minimum) && (f.Maximum == nil || value <= *f.Maximum)
	case "array":
		var values []string
		if raw.Kind() != '[' || json.Unmarshal(raw, &values) != nil || f.MinItems != nil && len(values) < *f.MinItems ||
			f.MaxItems != nil && len(values) > *f.MaxItems || len(values) > len(f.Choices) {
			return false
		}
		seen := map[string]bool{}
		for _, s := range values {
			if seen[s] || !has(s) {
				return false
			}
			seen[s] = true
		}
		return true
	}
	return false
}

func (form Form) validate(input jsontext.Value) error {
	var data map[string]jsontext.Value
	if len(input) > 128<<10 || input.Kind() != '{' || !validJSON(input) || json.Unmarshal(input, &data) != nil {
		return ErrInvalidForm
	}
	for _, field := range form.Fields {
		value, ok := data[field.Key]
		if !ok && !field.Required {
			continue
		}
		if !ok || !field.valid(value) {
			return ErrInvalidForm
		}
		delete(data, field.Key)
	}
	if len(data) > 0 {
		return ErrInvalidForm
	}
	return nil
}
