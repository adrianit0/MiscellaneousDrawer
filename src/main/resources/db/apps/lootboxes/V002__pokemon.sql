-- V002: la Pokédex descargada (LB-34, ADR-0046; specs/requisitos/lootboxes.md, «Datos»)

CREATE TABLE pokemon (
  number      INTEGER PRIMARY KEY,
  name        TEXT NOT NULL,
  genus       TEXT NOT NULL,
  description TEXT NOT NULL,
  types       TEXT NOT NULL,
  height      INTEGER NOT NULL,
  weight      INTEGER NOT NULL,
  sprite      TEXT NOT NULL,
  delivered   INTEGER NOT NULL DEFAULT 0
);
