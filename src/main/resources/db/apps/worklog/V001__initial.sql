-- V001: registros de trabajo de «Registrar trabajo» (specs/requisitos/worklog.md, «Datos», RT-10, RT-11)

CREATE TABLE entry (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  ticket         TEXT NOT NULL,
  time_spent     TEXT NOT NULL,
  work_date      TEXT NOT NULL,
  comment        TEXT,
  status         TEXT NOT NULL,
  message        TEXT,
  running_since  TEXT,
  created_at     TEXT NOT NULL,
  updated_at     TEXT NOT NULL
);

CREATE INDEX entry_status ON entry (status, id);
