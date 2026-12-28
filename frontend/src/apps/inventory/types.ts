import { ApiError } from '../../platform';

/** Un objeto del inventario (GET /items). */
export interface InventoryItem {
  id: string;
  name: string;
  rarity: string;
  count: number;
  firstAt: string;
  lastAt: string;
}

/** IN-16: lo que se sabe de un Pokémon conseguido. */
export interface Caught {
  name: string;
  genus: string;
  description: string;
  types: string[];
  /** En decímetros. */
  height: number;
  /** En hectogramos. */
  weight: number;
  rarity: string;
  caughtAt: string;
}

/** Una ficha de la Pokédex (GET /pokedex); caught es null si falta (IN-15). */
export interface PokedexEntry {
  number: number;
  sprite: string;
  caught: Caught | null;
}

/** IN-10, LB-26: los colores y nombres de las rarezas. */
const RARITIES: Record<string, { label: string; color: string }> = {
  common: { label: 'Común', color: 'var(--text)' },
  uncommon: { label: 'Poco común', color: 'var(--green)' },
  rare: { label: 'Raro', color: 'var(--blue)' },
  epic: { label: 'Épico', color: 'var(--violet)' },
  legendary: { label: 'Legendario', color: 'var(--gold)' },
};

export function rarity(id: string): { label: string; color: string } {
  return RARITIES[id] ?? RARITIES.common;
}

/** U-02: dd/MM/yyyy HH:mm en hora local. */
export function formatDate(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  const p = (n: number) => String(n).padStart(2, '0');
  return `${p(d.getDate())}/${p(d.getMonth() + 1)}/${d.getFullYear()} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

/** IN-14 */
export function numberLabel(n: number): string {
  return `N.º ${String(n).padStart(3, '0')}`;
}

/** IN-16: decímetros y hectogramos, en metros y kilos. */
export function tenths(value: number, unit: string): string {
  return `${(value / 10).toLocaleString('es', { maximumFractionDigits: 1 })} ${unit}`;
}

export function errorMessage(e: unknown): string {
  if (e instanceof ApiError) return e.message;
  return e instanceof Error ? e.message : 'Ha fallado la operación';
}
