import { useEffect } from 'react';
import { useMiniApp } from '../../platform';
import styles from './inventory.module.css';
import { Items } from './Items';
import { Pokedex } from './Pokedex';

/** IN-13 */
const SECTIONS = [
  { path: '', label: 'Objetos' },
  { path: '/pokedex', label: 'Pokédex' },
];

/** «Inventario» (IN-10 a IN-21): los objetos conseguidos en los cofres y la Pokédex. */
export function InventoryApp() {
  const { path, navigate, setSubtitle } = useMiniApp();
  const section = SECTIONS.find((s) => s.path === path) ?? SECTIONS[0];

  useEffect(() => {
    setSubtitle(section.label);
    return () => setSubtitle(null);
  }, [section.label, setSubtitle]);

  return (
    <div className={styles.app}>
      <nav className={styles.tabs} aria-label="Secciones">
        {SECTIONS.map((s) => (
          <button key={s.path} type="button" aria-current={s === section ? 'page' : undefined} onClick={() => navigate(s.path)}>
            {s.label}
          </button>
        ))}
      </nav>
      {section.path === '/pokedex' ? <Pokedex /> : <Items />}
    </div>
  );
}
