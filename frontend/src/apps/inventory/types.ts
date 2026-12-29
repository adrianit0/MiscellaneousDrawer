import { ApiError } from '../../platform';

/** Lo que hay en el inventario (GET /items). */
export interface Belongings {
  /** IN-33: los que se pueden gastar y, por día, los bloqueados. */
  tokens: { available: number; locked: { count: number; unlocksAt: string }[] };
  chests: { kind: string; name: string; count: number }[];
  items: InventoryItem[];
}

/** Un orbe o una ball. */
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

/** Un producto de la Tienda; max, los que se pueden comprar; missing y blocked, IN-25. */
export interface Offer {
  id: string;
  name: string;
  price: { id: string; name: string; count: number };
  max: number;
  missing: number | null;
  blocked: string | null;
}

/** La Tienda (GET /shop). */
export interface ShopData {
  tokens: number;
  balls: { id: string; name: string; rarity: string; count: number }[];
  products: Offer[];
}

export function isBall(id: string): boolean {
  return id.startsWith('ball-');
}

/** IN-22: cuánto de lo que se gasta. */
export function priceLabel(id: string, name: string, count: number): string {
  if (id === 'token') return count === 1 ? '1 token' : `${count} tokens`;
  return `${count} ${name}`;
}

/** IN-22: qué da un producto. */
export function gives(offer: Offer): string {
  if (offer.id === 'basic') return 'De 1 a 3 orbes';
  if (offer.id === 'pokemon') return 'De 1 a 3 Pokémon';
  if (isBall(offer.id)) return `1 ${offer.name}`;
  return '1 Pokémon que te falta';
}

/** IN-25: cuántos faltan de la rareza de un cofre especial, o por qué no se puede comprar. */
export function missingLabel(offer: Offer): string | null {
  if (offer.blocked === 'complete') return 'Ya tienes todos los de esta rareza';
  if (offer.blocked === 'covered') return 'Tus cofres sin abrir ya cubren los que te faltan';
  if (offer.blocked === 'pokedex_missing') return 'Falta descargar la Pokédex en Lootboxes';
  if (offer.missing === null) return null;
  return offer.missing === 1 ? 'Te falta 1' : `Te faltan ${offer.missing}`;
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
