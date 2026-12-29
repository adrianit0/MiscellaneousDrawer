import type { ReactNode } from 'react';
import { Icon } from './Icon';
import styles from './inventory.module.css';
import { Status } from './Status';
import { formatDate, isBall, rarity, type Belongings, type InventoryItem } from './types';
import { useSection } from './useSection';

/** Sección «Objetos» (IN-10 a IN-12, IN-18): los tokens, los cofres sin abrir, las balls y los orbes, de un vistazo. */
export function Items() {
  const { data, error, reload } = useSection<Belongings>('/items');
  const balls = data?.items.filter((i) => isBall(i.id)) ?? [];
  const orbs = data?.items.filter((i) => !isBall(i.id)) ?? [];
  const chests = data?.chests ?? [];
  const tokens = data?.tokens;
  const hasTokens = tokens !== undefined && (tokens.available > 0 || tokens.locked.length > 0);
  const total = [...balls, ...orbs, ...chests].reduce((sum, i) => sum + i.count, tokens?.available ?? 0);

  return (
    <>
      <Status loaded={data !== null} error={error} onRetry={reload} />
      {data && !hasTokens && total === 0 && (
        <p className={styles.empty}>
          Tu inventario está vacío. Los tokens se consiguen con los PE cerrados en Gestask y se gastan en la Tienda.
        </p>
      )}
      {data && (hasTokens || total > 0) && (
        <h2 className={styles.total}>{total === 1 ? '1 objeto' : `${total} objetos`}</h2>
      )}
      {(hasTokens || chests.length > 0) && (
        <Group title="Tokens y cofres" link={chests.length > 0 && <a href="#/apps/lootboxes">Abrir cofres</a>}>
          {hasTokens && (
            <li className={styles.card}>
              <Icon id="token" />
              <span className={styles.name}>Token</span>
              <span className={styles.count}>×{tokens.available}</span>
              {tokens.locked.map((l) => (
                <span key={l.unlocksAt} className={styles.detail}>
                  {l.count} {l.count === 1 ? 'bloqueado' : 'bloqueados'} hasta el {formatDate(l.unlocksAt)}
                </span>
              ))}
            </li>
          )}
          {chests.map((c) => (
            <li key={c.kind} className={styles.card}>
              <Icon id={c.kind} />
              <span className={styles.name}>{c.name}</span>
              <span className={styles.count}>×{c.count}</span>
            </li>
          ))}
        </Group>
      )}
      {balls.length > 0 && <Group title="Balls">{balls.map((i) => <Item key={i.id} item={i} />)}</Group>}
      {orbs.length > 0 && <Group title="Orbes">{orbs.map((i) => <Item key={i.id} item={i} />)}</Group>}
    </>
  );
}

function Group({ title, link, children }: { title: string; link?: ReactNode; children: ReactNode }) {
  return (
    <section className={styles.group}>
      <header>
        <h3>{title}</h3>
        {link}
      </header>
      <ul className={styles.grid} aria-label={title}>
        {children}
      </ul>
    </section>
  );
}

function Item({ item }: { item: InventoryItem }) {
  const r = rarity(item.rarity);
  const dates = `Primero: ${formatDate(item.firstAt)} · Último: ${formatDate(item.lastAt)}`;
  return (
    <li className={styles.card} tabIndex={0} title={dates}>
      <Icon id={item.id} rarity={item.rarity} />
      <span className={styles.name}>{item.name}</span>
      <span className={styles.rarity} style={{ color: r.color }}>
        {r.label}
      </span>
      <span className={styles.count}>×{item.count}</span>
      <span className={styles.dates}>{dates}</span>
    </li>
  );
}
