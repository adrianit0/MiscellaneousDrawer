-- V003: los cofres se compran en «Inventario» (LB-07, LB-09, ADR-0047; specs/requisitos/lootboxes.md, «Datos»)

-- LB-09: los cofres que dieron los PE, por día, para que «Inventario» los pase a tokens.
CREATE TABLE legacy_day (
  day      TEXT PRIMARY KEY,
  earned   INTEGER NOT NULL,
  unopened INTEGER NOT NULL
);

INSERT INTO legacy_day (day, earned, unopened)
SELECT d.day, d.chests, (SELECT count(*) FROM chest c WHERE c.earned_on = d.day AND c.opened_at IS NULL)
FROM day_points d WHERE d.chests > 0;

DROP TABLE day_points;

-- Quedan los abiertos: sus recompensas dicen qué Pokémon salieron (LB-33).
CREATE TABLE chest_new (
  seq       INTEGER PRIMARY KEY,
  id        TEXT NOT NULL UNIQUE,
  kind      TEXT NOT NULL,
  opened_at TEXT,
  delivered INTEGER NOT NULL DEFAULT 0
);

INSERT INTO chest_new (id, kind, opened_at, delivered)
SELECT c.id,
  CASE WHEN EXISTS (SELECT 1 FROM reward r WHERE r.chest_id = c.id AND r.item_id LIKE 'pokemon-%')
    THEN 'pokemon' ELSE 'basic' END,
  c.opened_at, c.delivered
FROM chest c WHERE c.opened_at IS NOT NULL ORDER BY c.opened_at, c.earned_on, c.seq;

DROP TABLE chest;

ALTER TABLE chest_new RENAME TO chest;
