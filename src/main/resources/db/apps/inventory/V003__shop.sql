-- V003: los tokens, los cofres sin abrir y la Tienda (ADR-0047; specs/requisitos/inventory.md, «Datos»)

CREATE TABLE meta (
  key   TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

INSERT INTO meta (key, value) VALUES ('tokens_spent', '0');

CREATE TABLE day_tokens (
  day    TEXT PRIMARY KEY,
  tokens INTEGER NOT NULL
);

CREATE TABLE chest (
  seq  INTEGER PRIMARY KEY AUTOINCREMENT,
  id   TEXT NOT NULL UNIQUE,
  kind TEXT NOT NULL,
  sent INTEGER NOT NULL DEFAULT 0
);
