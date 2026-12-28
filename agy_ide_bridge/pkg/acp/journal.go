package acp

import (
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"os"
	"path/filepath"
	"runtime"

	"github.com/google/uuid"
	_ "modernc.org/sqlite"
)

var (
	ErrUnsettled = errors.New("ACP review required")
	ErrStorage   = errors.New("ACP state unavailable")
	ErrConflict  = errors.New("ACP operation already reserved")
)

// No payloads, credentials, raw paths or arbitrary user labels in receipts.
// A crash leaves a reservation, never an invitation to replay the request.
type Journal struct {
	db   *sql.DB
	host string
}

func hashKey(parts ...string) string {
	b := encode(parts)
	digest := sha256.Sum256(b)
	return hex.EncodeToString(digest[:])
}

func openJournal(dir string) (*Journal, error) {
	if !filepath.IsAbs(dir) || os.MkdirAll(dir, 0700) != nil {
		return nil, ErrStorage
	}
	info, e := inspect(dir, true)
	if e != nil || runtime.GOOS != "windows" && info.Mode().Perm()&0077 != 0 {
		return nil, ErrStorage
	}
	path := filepath.Join(dir, "receipts.db")
	if fi, err := os.Lstat(path); err == nil && !fi.Mode().IsRegular() || err != nil && !os.IsNotExist(err) {
		return nil, ErrStorage
	}
	db, e := sql.Open("sqlite", path)
	if e != nil {
		return nil, ErrStorage
	}
	db.SetMaxOpenConns(1)
	fail := func() (*Journal, error) { db.Close(); return nil, ErrStorage }
	var version int
	if db.QueryRow("PRAGMA user_version").Scan(&version) != nil || version > 1 {
		return fail()
	}
	if _, e = db.Exec("PRAGMA busy_timeout=2000; PRAGMA synchronous=FULL"); e != nil {
		return fail()
	}
	if version == 0 {
		tx, e := db.Begin()
		if e != nil {
			return fail()
		}
		if _, e = tx.Exec(`CREATE TABLE IF NOT EXISTS operation (
   owner TEXT NOT NULL, nonce TEXT NOT NULL, digest TEXT NOT NULL, state TEXT NOT NULL,
   PRIMARY KEY(owner,nonce)) WITHOUT ROWID;
   CREATE TABLE IF NOT EXISTS lease (owner TEXT PRIMARY KEY, generation TEXT NOT NULL) WITHOUT ROWID;
   PRAGMA user_version=1`); e != nil {
			tx.Rollback()
			return fail()
		}
		if tx.Commit() != nil {
			return fail()
		}
	}
	if _, e = db.Exec("CREATE TABLE IF NOT EXISTS identity (singleton INTEGER PRIMARY KEY CHECK(singleton=1), host TEXT NOT NULL)"); e != nil {
		return fail()
	}
	if _, e = db.Exec("INSERT OR IGNORE INTO identity VALUES (1, ?)", uuid.NewString()); e != nil {
		return fail()
	}
	var host string
	if db.QueryRow("SELECT host FROM identity WHERE singleton=1").Scan(&host) != nil || uuid.Validate(host) != nil {
		return fail()
	}
	return &Journal{db, host}, nil
}

func changed(res sql.Result, err error) error {
	if err != nil {
		return ErrStorage
	}
	n, e := res.RowsAffected()
	if e != nil {
		return ErrStorage
	}
	if n != 1 {
		return ErrConflict
	}
	return nil
}

func (j *Journal) claim(owner, generation string) error {
	return changed(j.db.Exec("INSERT INTO lease VALUES(?,?) ON CONFLICT DO NOTHING", owner, generation))
}

func (j *Journal) release(owner, generation string) error {
	return changed(j.db.Exec("DELETE FROM lease WHERE owner=? AND generation=?", owner, generation))
}

func (j *Journal) reserve(owner, nonce, body string) error {
	return changed(j.db.Exec("INSERT INTO operation VALUES(?,?,?,'unconfirmed') ON CONFLICT DO NOTHING", owner, hashKey(nonce), body))
}

func (j *Journal) settle(owner, nonce, state string) error {
	return changed(j.db.Exec("UPDATE operation SET state=? WHERE owner=? AND nonce=? AND state='unconfirmed'", state, owner, hashKey(nonce)))
}

func (j *Journal) receipt(owner, nonce string) (string, error) {
	var state string
	err := j.db.QueryRow("SELECT state FROM operation WHERE owner=? AND nonce=?", owner, hashKey(nonce)).Scan(&state)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrStale
	}
	if err != nil {
		return "", ErrStorage
	}
	return state, nil
}
