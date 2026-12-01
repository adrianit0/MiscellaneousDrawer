-- V001: esquema inicial de «Seguimiento de PR» (specs/requisitos/prchecks.md, «Datos»)

CREATE TABLE pull (
  id                  INTEGER PRIMARY KEY AUTOINCREMENT,
  repository          TEXT NOT NULL,
  number              INTEGER NOT NULL,
  title               TEXT NOT NULL,
  source_branch       TEXT,
  destination_branch  TEXT,
  link                TEXT,
  created_on          TEXT,
  state               TEXT NOT NULL,
  closed_at           TEXT,
  auto_review         TEXT NOT NULL DEFAULT 'todo',
  sonar               TEXT NOT NULL DEFAULT 'todo',
  manual_review       TEXT NOT NULL DEFAULT 'todo',
  qa                  TEXT NOT NULL DEFAULT 'todo',
  demo                TEXT NOT NULL DEFAULT 'todo',
  first_seen          TEXT NOT NULL,
  UNIQUE (repository, number)
);

CREATE INDEX pull_state ON pull (state);
