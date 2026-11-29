-- V002: lotes de «Registrar trabajo» (specs/requisitos/worklog.md, «Datos», RT-17 a RT-19)

CREATE TABLE batch (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  created_at  TEXT NOT NULL,
  notified    INTEGER NOT NULL DEFAULT 0
);

ALTER TABLE entry ADD COLUMN batch_id INTEGER REFERENCES batch (id);
