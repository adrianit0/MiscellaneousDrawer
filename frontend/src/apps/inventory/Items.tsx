import type { CSSProperties } from 'react';
import styles from './inventory.module.css';
import { Status } from './Status';
import { formatDate, rarity, type InventoryItem } from './types';
import { useSection } from './useSection';

/** Sección «Objetos» (IN-10 a IN-12): los objetos conseguidos en los cofres, de un vistazo. */
export function Items() {
  const { data, error, reload } = useSection<{ items: InventoryItem[] }>('/items');
  const items = data?.items;
  const total = items?.reduce((sum, i) => sum + i.count, 0) ?? 0;

  return (
    <>
      <Status loaded={data !== null} error={error} onRetry={reload} />
      {items && items.length === 0 && (
        <div className={styles.empty}>
          <p>Todavía no tienes objetos. Se consiguen abriendo cofres en Lootboxes.</p>
          <a href="#/apps/lootboxes">Ir a Lootboxes</a>
        </div>
      )}
      {items && items.length > 0 && (
        <>
          <h2 className={styles.total}>{total === 1 ? '1 objeto' : `${total} objetos`}</h2>
          <ul className={styles.grid} aria-label="Objetos">
            {items.map((item) => {
              const r = rarity(item.rarity);
              const dates = `Primero: ${formatDate(item.firstAt)} · Último: ${formatDate(item.lastAt)}`;
              return (
                <li key={item.id} className={styles.card} tabIndex={0} title={dates}>
                  <span className={styles.orb} style={{ '--rarity': r.color } as CSSProperties} aria-hidden="true" />
                  <span className={styles.name}>{item.name}</span>
                  <span className={styles.rarity} style={{ color: r.color }}>
                    {r.label}
                  </span>
                  <span className={styles.count}>×{item.count}</span>
                  <span className={styles.dates}>{dates}</span>
                </li>
              );
            })}
          </ul>
        </>
      )}
    </>
  );
}
