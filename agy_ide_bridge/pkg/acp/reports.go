package acp

import (
	"crypto/rand"
	"database/sql"
	"encoding/json/v2"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"time"
)

// Neither the prompt nor the raw provider transcript is a report. Evidence
// keeps provenance: a proposed diff is never an observed write.
type AssignmentEvidence struct {
	Source string `json:"source"`
	Kind   string `json:"kind"`
	Label  string `json:"label"`
	Status string `json:"status"`
}
type AssignmentReport struct {
	ID           string               `json:"id"`
	Group        string               `json:"group"`
	Worker       string               `json:"worker"`
	Profile      string               `json:"profile"`
	Policy       string               `json:"policy"`
	Created      int64                `json:"created"`
	Finished     int64                `json:"finished"`
	Stage        string               `json:"stage"`
	Outcome      string               `json:"outcome"`
	Text         string               `json:"text"`
	Truncated    bool                 `json:"truncated"`
	Uncertain    bool                 `json:"uncertain"`
	Partial      bool                 `json:"partial"`
	Followup     bool                 `json:"followup"`
	Pending      int                  `json:"pending"`
	Background   int                  `json:"background"`
	HasDetail    bool                 `json:"hasDetail"`
	Continuation bool                 `json:"continuation"`
	Evidence     []AssignmentEvidence `json:"evidence"`
}
type assignmentRecord struct {
	Report    AssignmentReport `json:"report"`
	Detail    []string         `json:"detail,omitempty"`
	Origin    string           `json:"origin"`
	Receipt   string           `json:"receipt,omitempty"`
	Consumer  string           `json:"consumer,omitempty"`
	Batch     string           `json:"batch,omitempty"`
	Claim     string           `json:"claim,omitempty"`
	Delivered int64            `json:"delivered,omitempty"`
}
type ReportDelivery struct {
	Recovered    bool               `json:"recovered,omitempty"`
	Reports      []AssignmentReport `json:"reports"`
	Receipt      string             `json:"receipt,omitempty"`
	Continuation bool               `json:"continuation"`
}
type reportStore struct {
	db     *sql.DB
	lock   *os.File
	signal chan struct{}
}
type reportOwner struct {
	scope, chat, consumer string
	resumed               bool
}

func (o reportOwner) permitted(r assignmentRecord) bool {
	return o.scope != "" && o.consumer != "" && (o.chat == r.Origin || o.resumed) && r.Consumer == o.consumer
}

// The database is private to one host. An exclusive owner lets recovery
// distinguish interrupted workers from assignments running in another process.
func openReports(dir string) (*reportStore, error) {
	name := filepath.Join(dir, "assignments.db")
	for _, file := range []string{name, name + ".lock"} {
		if info, e := os.Lstat(file); e == nil && !info.Mode().IsRegular() || e != nil && !os.IsNotExist(e) {
			return nil, ErrStorage
		}
	}
	lock, e := os.OpenFile(name+".lock", os.O_CREATE|os.O_RDWR, 0600)
	if e != nil {
		return nil, ErrStorage
	}
	if !lockTextFile(lock) {
		lock.Close()
		return nil, ErrConflict
	}
	db, e := sql.Open("sqlite", name)
	if e != nil {
		lock.Close()
		return nil, ErrStorage
	}
	db.SetMaxOpenConns(1)
	failure := func() (*reportStore, error) { db.Close(); lock.Close(); return nil, ErrStorage }
	var version int
	if db.QueryRow("PRAGMA user_version").Scan(&version) != nil || version > 1 {
		return failure()
	}
	if _, e = db.Exec(`PRAGMA busy_timeout=1500;PRAGMA synchronous=FULL;
		CREATE TABLE IF NOT EXISTS assignment (
		id TEXT PRIMARY KEY, owner TEXT NOT NULL, created INTEGER NOT NULL,
		status TEXT NOT NULL, payload BLOB NOT NULL) WITHOUT ROWID;
		CREATE INDEX IF NOT EXISTS byparent ON assignment(owner,created);
		PRAGMA user_version=1`); e != nil {
		return failure()
	}
	if os.Chmod(name, 0600) != nil {
		return failure()
	}
	s := &reportStore{db: db, lock: lock, signal: make(chan struct{})}
	rows, e := db.Query(`SELECT id,payload FROM assignment WHERE status IN ('running','waiting') LIMIT 512`)
	if e != nil {
		return failure()
	}
	var interrupted []assignmentRecord
	for rows.Next() {
		var id string
		var b []byte
		var rec assignmentRecord
		if rows.Scan(&id, &b) != nil || decodeReport(b, &rec) != nil || rec.Report.ID != id {
			rows.Close()
			return failure()
		}
		interrupted = append(interrupted, rec)
	}
	if rows.Err() != nil || rows.Close() != nil {
		return failure()
	}
	for _, rec := range interrupted {
		rec.Report.Stage = "ready"
		rec.Report.Outcome = "unconfirmed"
		rec.Report.Uncertain = true
		rec.Report.Partial = true
		rec.Report.Finished = time.Now().UnixMilli()
		if e := s.update(rec); e != nil {
			return failure()
		}
	}
	return s, nil
}
func (s *reportStore) notify() { close(s.signal); s.signal = make(chan struct{}) }
func (s *reportStore) close()  { close(s.signal); s.db.Close(); s.lock.Close() }
func decodeReport(data []byte, r *assignmentRecord) error {
	if len(data) > 512<<10 || json.Unmarshal(data, r, json.RejectUnknownMembers(true)) != nil || r.Report.ID == "" || r.Origin == "" || r.Consumer == "" {
		return ErrStorage
	}
	return nil
}
func (s *reportStore) save(o reportOwner, rec assignmentRecord) error {
	if !o.permitted(rec) {
		return ErrDenied
	}
	var count int
	if s.db.QueryRow("SELECT COUNT(*) FROM assignment").Scan(&count) != nil {
		return ErrStorage
	}
	if count >= 512 {
		return ErrCapacity
	}
	b := encode(rec)
	if len(b) == 0 || len(b) > 512<<10 {
		return ErrCapacity
	}
	e := changed(s.db.Exec("INSERT INTO assignment VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING", rec.Report.ID, o.scope, rec.Report.Created, rec.Report.Stage, []byte(b)))
	if e == nil {
		s.notify()
	}
	return e
}
func (s *reportStore) update(rec assignmentRecord) error {
	b := encode(rec)
	if len(b) == 0 || len(b) > 512<<10 {
		return ErrCapacity
	}
	e := changed(s.db.Exec("UPDATE assignment SET status=?,payload=? WHERE id=? AND status IN ('running','waiting')", rec.Report.Stage, []byte(b), rec.Report.ID))
	if e == nil {
		s.notify()
	}
	return e
}
func (s *reportStore) get(o reportOwner, id string) (assignmentRecord, error) {
	var r assignmentRecord
	var b []byte
	e := s.db.QueryRow("SELECT payload FROM assignment WHERE id=? AND owner=?", id, o.scope).Scan(&b)
	if errors.Is(e, sql.ErrNoRows) {
		return r, ErrStale
	}
	if e != nil || decodeReport(b, &r) != nil || r.Report.ID != id {
		return assignmentRecord{}, ErrStorage
	}
	if !o.permitted(r) {
		return assignmentRecord{}, ErrDenied
	}
	return r, nil
}
func (s *reportStore) list(o reportOwner, group string) ([]AssignmentReport, error) {
	rows, e := s.db.Query("SELECT payload FROM assignment WHERE owner=? ORDER BY created DESC,id ASC LIMIT 512", o.scope)
	if e != nil {
		return nil, ErrStorage
	}
	defer rows.Close()
	out := []AssignmentReport{}
	for rows.Next() {
		var b []byte
		var r assignmentRecord
		if rows.Scan(&b) != nil || decodeReport(b, &r) != nil {
			return nil, ErrStorage
		}
		if !o.permitted(r) || group != "" && r.Report.Group != group {
			continue
		}
		row := r.Report
		// List calls reveal neither details nor full bodies.
		row.Text = ""
		row.Evidence = nil
		out = append(out, row)
	}
	if rows.Err() != nil {
		return nil, ErrStorage
	}
	return out, nil
}

// A batch is claimed atomically. Losing an acknowledgment lets only the same
// consumer recover the same receipt. A claim never starts a provider turn.
func (s *reportStore) deliver(o reportOwner, ids []string, nonce, receipt string, manual bool) (ReportDelivery, error) {
	var out ReportDelivery
	if len(ids) < 1 || len(ids) > 16 || !validID(nonce) {
		return out, ErrDenied
	}
	ids = slices.Clone(ids)
	slices.Sort(ids)
	digest := hashKey(o.scope, o.consumer, nonce, string(encode(ids)))
	next := make([]assignmentRecord, 0, len(ids))
	var group string
	var recovered bool
	token := rand.Text()
	ack := receipt != ""
	out.Continuation = !ack
	for i, id := range ids {
		if i > 0 && ids[i-1] == id {
			return ReportDelivery{}, ErrDenied
		}
		rec, e := s.get(o, id)
		if e != nil {
			return ReportDelivery{}, e
		}
		row := rec.Report
		if i == 0 {
			group = row.Group
			recovered = row.Stage == "claimed"
			if recovered {
				token = rec.Receipt
			}
		}
		if group != row.Group || group == "" && len(ids) > 1 {
			return ReportDelivery{}, ErrConflict
		}
		if ack {
			if rec.Batch != digest || rec.Receipt != receipt || row.Stage != "claimed" && row.Stage != "delivered" {
				return ReportDelivery{}, ErrStale
			}
			if row.Stage == "delivered" {
				continue
			}
			rec.Report.Stage = "delivered"
			rec.Delivered = time.Now().UnixMilli()
		} else {
			if row.Stage != "ready" && row.Stage != "claimed" || recovered != (row.Stage == "claimed") || recovered && (rec.Batch != digest || rec.Receipt != token) {
				return ReportDelivery{}, ErrConflict
			}
			unsafe := row.Uncertain || row.Partial || row.Followup || row.Pending > 0 || row.Background > 0
			if !manual && (row.Policy == "notify" || unsafe) {
				return ReportDelivery{}, ErrDenied
			}
			out.Continuation = out.Continuation && row.Continuation && !unsafe && row.Policy == "background" && row.Outcome == "end_turn" && !recovered
			rec.Batch = digest
			rec.Claim = hashKey(nonce)
			rec.Receipt = token
			rec.Report.Stage = "claimed"
			out.Reports = append(out.Reports, rec.Report)
		}
		next = append(next, rec)
	}
	tx, e := s.db.Begin()
	if e != nil {
		return ReportDelivery{}, ErrStorage
	}
	defer tx.Rollback()
	for _, rec := range next {
		body := encode(rec)
		if len(body) == 0 || len(body) > 512<<10 {
			return ReportDelivery{}, ErrCapacity
		}
		if e := changed(tx.Exec("UPDATE assignment SET status=?,payload=? WHERE id=? AND owner=? AND status IN ('claimed','ready')", rec.Report.Stage, []byte(body), rec.Report.ID, o.scope)); e != nil {
			return ReportDelivery{}, e
		}
	}
	if tx.Commit() != nil {
		return ReportDelivery{}, ErrStorage
	}
	if !ack {
		out.Receipt = token
		out.Recovered = recovered
	}
	s.notify()
	return out, nil
}
