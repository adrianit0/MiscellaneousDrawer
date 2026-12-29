import type { CSSProperties } from 'react';
import styles from './inventory.module.css';
import { rarity } from './types';

/** IN-10, IN-22: el dibujo de un token, un cofre, una ball o un orbe, por su identificador. */
export function Icon({ id, rarity: rarityId, small }: { id: string; rarity?: string; small?: boolean }) {
  const size = small ? ` ${styles.small}` : '';
  if (id === 'token') return <span className={styles.token + size} aria-hidden="true" />;
  if (id.startsWith('ball-')) return <span className={styles.ball + size} data-ball={id} aria-hidden="true" />;
  if (id === 'basic' || id === 'pokemon' || id.startsWith('special-')) {
    const special = id.startsWith('special-') ? rarity(id.slice('special-'.length)).color : null;
    return (
      <span
        className={styles.chest}
        data-chest={id}
        style={special ? ({ '--lid': special } as CSSProperties) : undefined}
        aria-hidden="true"
      />
    );
  }
  return (
    <span
      className={styles.orb + size}
      style={{ '--rarity': rarity(rarityId ?? 'common').color } as CSSProperties}
      aria-hidden="true"
    />
  );
}
