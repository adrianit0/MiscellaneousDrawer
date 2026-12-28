-- V002: la Pokédex y los Pokémon conseguidos (IN-06, IN-07, ADR-0046; specs/requisitos/inventory.md, «Datos»)

CREATE TABLE pokedex_entry (
  number      INTEGER PRIMARY KEY,
  name        TEXT NOT NULL,
  genus       TEXT NOT NULL,
  description TEXT NOT NULL,
  types       TEXT NOT NULL,
  height      INTEGER NOT NULL,
  weight      INTEGER NOT NULL,
  rarity      TEXT NOT NULL,
  sprite      TEXT NOT NULL
);

CREATE TABLE caught_pokemon (
  number    INTEGER PRIMARY KEY,
  caught_at TEXT NOT NULL
);
