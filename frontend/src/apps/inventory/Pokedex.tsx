import { useEffect, useRef, useState } from 'react';
import styles from './inventory.module.css';
import { Status } from './Status';
import { formatDate, numberLabel, rarity, tenths, type Caught, type PokedexEntry } from './types';
import { useSection } from './useSection';

/** Sección «Pokédex» (IN-14 a IN-17): los 151 en orden numérico, con los que faltan en silueta. */
export function Pokedex() {
  const { data, error, reload } = useSection<{ entries: PokedexEntry[] }>('/pokedex');
  const [selected, setSelected] = useState<number | null>(null);
  const opener = useRef<HTMLElement | null>(null);
  const entries = data?.entries;
  const caught = entries?.filter((e) => e.caught !== null).length ?? 0;
  const open = entries?.find((e) => e.number === selected);

  const close = () => {
    setSelected(null);
    opener.current?.focus();
  };

  return (
    <>
      <Status loaded={data !== null} error={error} onRetry={reload} />
      {entries && entries.length === 0 && (
        <div className={styles.empty}>
          <p>La Pokédex todavía no está descargada. Se descarga en Lootboxes, al elegir el cofre de Pokémon.</p>
          <a href="#/apps/lootboxes">Ir a Lootboxes</a>
        </div>
      )}
      {entries && entries.length > 0 && (
        <>
          <h2 className={styles.total}>
            {caught} / {entries.length}
          </h2>
          <ul className={styles.grid} aria-label="Pokédex">
            {entries.map((entry) =>
              entry.caught ? (
                <li key={entry.number}>
                  <button
                    type="button"
                    className={`${styles.card} ${styles.pokemon}`}
                    onClick={(e) => {
                      opener.current = e.currentTarget;
                      setSelected(entry.number);
                    }}
                  >
                    <span className={styles.number}>{numberLabel(entry.number)}</span>
                    <img className={styles.sprite} src={entry.sprite} alt="" loading="lazy" />
                    <span className={styles.name}>{entry.caught.name}</span>
                    <span className={styles.rarity} style={{ color: rarity(entry.caught.rarity).color }}>
                      {rarity(entry.caught.rarity).label}
                    </span>
                  </button>
                </li>
              ) : (
                <li key={entry.number} className={`${styles.card} ${styles.missing}`}>
                  <span className={styles.number}>{numberLabel(entry.number)}</span>
                  <img className={`${styles.sprite} ${styles.silhouette}`} src={entry.sprite} alt="" loading="lazy" />
                  <span className={styles.name}>???</span>
                </li>
              ),
            )}
          </ul>
        </>
      )}
      {open?.caught && <Card number={open.number} sprite={open.sprite} caught={open.caught} onClose={close} />}
    </>
  );
}

/** IN-16: la ficha de uno conseguido. */
function Card({ number, sprite, caught, onClose }: { number: number; sprite: string; caught: Caught; onClose: () => void }) {
  const closeRef = useRef<HTMLButtonElement>(null);
  const r = rarity(caught.rarity);

  useEffect(() => closeRef.current?.focus(), []);

  return (
    <div className={styles.overlay} data-testid="overlay" onClick={onClose}>
      <div
        className={styles.dialog}
        role="dialog"
        aria-modal="true"
        aria-label={caught.name}
        onClick={(e) => e.stopPropagation()}
        onKeyDown={(e) => {
          if (e.key === 'Escape') {
            e.preventDefault();
            e.stopPropagation();
            onClose();
          }
        }}
      >
        <header className={styles.dialogHead}>
          <img className={styles.sprite} src={sprite} alt="" />
          <div>
            <span className={styles.number}>{numberLabel(number)}</span>
            <h2>{caught.name}</h2>
            <span className={styles.muted}>{caught.genus}</span>
          </div>
        </header>
        <p>{caught.description}</p>
        <dl className={styles.facts}>
          <dt>Tipo</dt>
          <dd>{caught.types.join(' y ')}</dd>
          <dt>Altura</dt>
          <dd>{tenths(caught.height, 'm')}</dd>
          <dt>Peso</dt>
          <dd>{tenths(caught.weight, 'kg')}</dd>
          <dt>Rareza</dt>
          <dd style={{ color: r.color }}>{r.label}</dd>
          <dt>Conseguido</dt>
          <dd>{formatDate(caught.caughtAt)}</dd>
        </dl>
        <div className={styles.dialogActions}>
          <button ref={closeRef} type="button" onClick={onClose}>
            Cerrar
          </button>
        </div>
      </div>
    </div>
  );
}
