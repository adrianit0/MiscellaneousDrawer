import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useMemo, useState } from 'react';
import { InventoryApp } from '../apps/inventory/InventoryApp';
import {
  formatDate,
  type Belongings,
  type InventoryItem,
  type Offer,
  type PokedexEntry,
  type ShopData,
} from '../apps/inventory/types';
import { createAppApi } from '../platform/appApi';
import { installFakeServer, resetShell, type Call, type FakeServer } from './fakeServer';
import { InApp, testContext } from './miniApp';

/** IN-10 a IN-25: la interfaz de «Inventario», con su API simulada. Datos inventados. */

const BASE = '/api/apps/inventory';

const GOLD: InventoryItem = {
  id: 'orb-gold',
  name: 'Orbe dorado',
  rarity: 'legendary',
  count: 1,
  firstAt: '2026-11-21T07:10:00Z',
  lastAt: '2026-11-21T07:10:00Z',
};
const WHITE: InventoryItem = {
  id: 'orb-white',
  name: 'Orbe blanco',
  rarity: 'common',
  count: 12,
  firstAt: '2026-11-20T07:00:00Z',
  lastAt: '2026-11-22T07:05:00Z',
};

const BALL: InventoryItem = { ...WHITE, id: 'ball-super', name: 'Super Ball', rarity: 'uncommon', count: 4 };
const NO_TOKENS: Belongings['tokens'] = { available: 0, locked: [] };

const CAUGHT: PokedexEntry = {
  number: 2,
  sprite: 'data:image/png;base64,AAAA',
  caught: {
    name: 'Criatura 2',
    genus: 'Criatura inventada',
    description: 'Vive en las pruebas.',
    types: ['Papel', 'Tinta'],
    height: 7,
    weight: 1305,
    rarity: 'epic',
    caughtAt: '2026-12-21T07:10:00Z',
  },
};
const missing = (number: number): PokedexEntry => ({ number, sprite: 'data:image/png;base64,BBBB', caught: null });

let server: FakeServer;
let items: InventoryItem[];
let tokens: Belongings['tokens'];
let chests: Belongings['chests'];
let shop: ShopData;
let failBuy: boolean;
let notices: { text: string; kind: string | undefined }[];
let entries: PokedexEntry[];
let subtitles: (string | null)[];
let fail: boolean;

function route(call: Call): { status?: number; body?: unknown } | undefined {
  if (call.url === `${BASE}/items` && call.method === 'GET') {
    if (fail) return { status: 500, body: { code: 'internal_error', message: 'Error interno', details: null } };
    return { body: { tokens, chests, items } };
  }
  if (call.url === `${BASE}/shop` && call.method === 'GET') return { body: shop };
  if (/\/shop\/[^/]+\/buy$/.test(call.url) && call.method === 'POST') {
    if (failBuy) return { status: 409, body: { code: 'not_enough', message: 'No tienes suficiente', details: null } };
    shop = { ...shop, tokens: 1 };
    return { body: shop };
  }
  if (call.url === `${BASE}/pokedex` && call.method === 'GET') {
    if (fail) return { status: 500, body: { code: 'internal_error', message: 'Error interno', details: null } };
    return { body: { entries } };
  }
  return undefined;
}

const api = createAppApi('inventory');

function Harness({ active = true, start = '' }: { active?: boolean; start?: string }) {
  const [path, navigate] = useState(start);
  const value = useMemo(
    () => testContext({ id: 'inventory', api, active, path, navigate, setSubtitle: (s) => subtitles.push(s), notify: (text, kind) => notices.push({ text, kind }) }),
    [active, path],
  );
  return (
    <InApp value={value}>
      <InventoryApp />
    </InApp>
  );
}

beforeEach(() => {
  resetShell();
  items = [GOLD, WHITE];
  tokens = NO_TOKENS;
  chests = [];
  notices = [];
  failBuy = false;
  entries = [missing(1), CAUGHT, missing(3)];
  subtitles = [];
  fail = false;
  server = installFakeServer({ appRoutes: route });
});

describe('IN-10 a IN-21 inventario', () => {
  it('IN-10: muestra el total y una tarjeta por objeto, en el orden del servidor, y solo los grupos que hay', async () => {
    render(<Harness />);
    expect(await screen.findByRole('heading', { name: '13 objetos' })).toBeTruthy();
    const cards = within(screen.getByRole('list', { name: 'Orbes' })).getAllByRole('listitem');
    expect(cards.map((c) => c.textContent?.split('Primero')[0])).toEqual(['Orbe doradoLegendario×1', 'Orbe blancoComún×12']);
    expect(screen.getAllByRole('list').map((l) => l.getAttribute('aria-label'))).toEqual(['Orbes']);
  });

  it('IN-10, IN-18: tokens, cofres y balls, con los tokens bloqueados y el enlace para abrir', async () => {
    tokens = { available: 7, locked: [{ count: 5, unlocksAt: '2026-12-29T07:00:00Z' }, { count: 1, unlocksAt: '2026-12-30T07:00:00Z' }] };
    chests = [{ kind: 'basic', name: 'Cofre de orbes', count: 2 }, { kind: 'special-rare', name: 'Cofre especial raro', count: 1 }];
    items = [BALL, WHITE];
    render(<Harness />);
    // 7 tokens, 3 cofres, 4 balls y 12 orbes: los bloqueados no cuentan.
    expect(await screen.findByRole('heading', { name: '26 objetos' })).toBeTruthy();
    const cards = within(screen.getByRole('list', { name: 'Tokens y cofres' })).getAllByRole('listitem');
    expect(cards.map((c) => c.textContent)).toEqual([
      `Token×75 bloqueados hasta el ${formatDate('2026-12-29T07:00:00Z')}1 bloqueado hasta el ${formatDate('2026-12-30T07:00:00Z')}`,
      'Cofre de orbes×2',
      'Cofre especial raro×1',
    ]);
    expect(screen.getByRole('link', { name: 'Abrir cofres' }).getAttribute('href')).toBe('#/apps/lootboxes');
    const balls = within(screen.getByRole('list', { name: 'Balls' })).getAllByRole('listitem');
    expect(balls.map((c) => c.textContent?.split('Primero')[0])).toEqual(['Super BallPoco común×4']);
    expect(screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual(['Tokens y cofres', 'Balls', 'Orbes']);
  });

  it('IN-18: con todos los tokens bloqueados también se ven', async () => {
    tokens = { available: 0, locked: [{ count: 3, unlocksAt: '2026-12-29T07:00:00Z' }] };
    items = [];
    render(<Harness />);
    expect(await screen.findByText(`3 bloqueados hasta el ${formatDate('2026-12-29T07:00:00Z')}`)).toBeTruthy();
    expect(screen.queryByText(/Tu inventario está vacío/)).toBeNull();
    expect(screen.queryByRole('link', { name: 'Abrir cofres' })).toBeNull();
  });

  it('IN-12: cada tarjeta lleva la fecha del primero y del último', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '13 objetos' });
    const card = within(screen.getByRole('list', { name: 'Orbes' })).getAllByRole('listitem')[1];
    const expected = `Primero: ${formatDate(WHITE.firstAt)} · Último: ${formatDate(WHITE.lastAt)}`;
    expect(card.getAttribute('title')).toBe(expected);
    expect(card.tabIndex).toBe(0);
    expect(formatDate('2026-01-05T09:07:00')).toBe('05/01/2026 09:07');
  });

  it('IN-11: sin nada, lo dice', async () => {
    items = [];
    render(<Harness />);
    expect(
      await screen.findByText(
        'Tu inventario está vacío. Los tokens se consiguen con los PE cerrados en Gestask y se gastan en la Tienda.',
      ),
    ).toBeTruthy();
  });

  it('IN-20: un fallo al cargar se dice con «Reintentar»', async () => {
    fail = true;
    render(<Harness />);
    expect((await screen.findByRole('alert')).textContent).toContain('Error interno');
    fail = false;
    fireEvent.click(screen.getByRole('button', { name: 'Reintentar' }));
    expect(await screen.findByRole('heading', { name: '13 objetos' })).toBeTruthy();
  });

  it('IN-21: vuelve a pedir los objetos al mostrarse de nuevo', async () => {
    const view = render(<Harness />);
    await screen.findByRole('heading', { name: '13 objetos' });
    view.rerender(<Harness active={false} />);
    items = [{ ...WHITE, count: 1 }];
    view.rerender(<Harness active />);
    expect(await screen.findByRole('heading', { name: '1 objeto' })).toBeTruthy();
    await waitFor(() => expect(server.callsTo('GET', `${BASE}/items`)).toHaveLength(2));
  });
});

describe('IN-13 a IN-17 Pokédex', () => {
  const cards = () => within(screen.getByRole('list', { name: 'Pokédex' })).getAllByRole('listitem');

  it('IN-13: se cambia de sección y la miga de pan la dice', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '13 objetos' });
    expect(screen.getByRole('button', { name: 'Objetos' }).getAttribute('aria-current')).toBe('page');
    fireEvent.click(screen.getByRole('button', { name: 'Pokédex' }));
    expect(await screen.findByRole('heading', { name: '1 / 3' })).toBeTruthy();
    expect(screen.queryByRole('list', { name: 'Orbes' })).toBeNull();
    expect(subtitles.filter(Boolean)).toEqual(['Objetos', 'Pokédex']);
  });

  it('IN-14, IN-15: en orden numérico, con silueta y «???» en los que faltan', async () => {
    render(<Harness start="/pokedex" />);
    await screen.findByRole('heading', { name: '1 / 3' });
    expect(cards().map((c) => c.textContent)).toEqual(['N.º 001???', 'N.º 002Criatura 2Épico', 'N.º 003???']);
    const silhouettes = cards().map((c) => /silhouette/.test(c.querySelector('img')?.className ?? ''));
    expect(silhouettes).toEqual([true, false, true]);
    // IN-15: los que faltan no se pueden pulsar.
    expect(cards().map((c) => within(c).queryAllByRole('button').length)).toEqual([0, 1, 0]);
  });

  it('IN-16: la ficha de uno conseguido, que se cierra con Esc, «Cerrar» o pulsando fuera', async () => {
    render(<Harness start="/pokedex" />);
    const card = await screen.findByRole('button', { name: /Criatura 2/ });
    fireEvent.click(card);
    const dialog = screen.getByRole('dialog', { name: 'Criatura 2' });
    for (const text of ['N.º 002', 'Criatura inventada', 'Vive en las pruebas.', 'Papel y Tinta', '0,7 m', '130,5 kg', 'Épico']) {
      expect(dialog.textContent).toContain(text);
    }
    expect(dialog.textContent).toContain(formatDate('2026-12-21T07:10:00Z'));
    fireEvent.keyDown(dialog, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(card);

    fireEvent.click(card);
    fireEvent.click(screen.getByRole('dialog'));
    fireEvent.click(screen.getByRole('button', { name: 'Cerrar' }));
    expect(screen.queryByRole('dialog')).toBeNull();

    fireEvent.click(card);
    fireEvent.click(screen.getByTestId('overlay'));
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('IN-17: sin descargar, lo dice y enlaza a «Lootboxes»', async () => {
    entries = [];
    render(<Harness start="/pokedex" />);
    expect(await screen.findByText(/La Pokédex todavía no está descargada\./)).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Ir a Lootboxes' }).getAttribute('href')).toBe('#/apps/lootboxes');
  });

  it('IN-20, IN-21: el error con «Reintentar», y vuelve a pedirla al mostrarse', async () => {
    fail = true;
    const view = render(<Harness start="/pokedex" />);
    expect((await screen.findByRole('alert')).textContent).toContain('Error interno');
    fail = false;
    fireEvent.click(screen.getByRole('button', { name: 'Reintentar' }));
    await screen.findByRole('heading', { name: '1 / 3' });
    view.rerender(<Harness start="/pokedex" active={false} />);
    entries = [{ ...CAUGHT, number: 1 }, CAUGHT, missing(3)];
    view.rerender(<Harness start="/pokedex" />);
    expect(await screen.findByRole('heading', { name: '2 / 3' })).toBeTruthy();
  });
});

describe('IN-22 a IN-25 Tienda', () => {
  const TOKEN = { id: 'token', name: 'Token', count: 1 };
  const offer = (id: string, name: string, price: Offer['price'], max: number, extra: Partial<Offer> = {}): Offer => ({
    id,
    name,
    price,
    max,
    missing: null,
    blocked: null,
    ...extra,
  });
  const price = (id: string, name: string, count: number) => ({ id, name, count });
  const button = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement;
  const list = (name: string) =>
    within(screen.getByRole('list', { name }))
      .getAllByRole('listitem')
      .map((li) => li.textContent);
  const buys = () => server.calls.filter((c) => c.method === 'POST');

  beforeEach(() => {
    shop = {
      tokens: 7,
      balls: [
        { id: 'ball-poke', name: 'Poké Ball', rarity: 'common', count: 9 },
        { id: 'ball-super', name: 'Super Ball', rarity: 'uncommon', count: 0 },
      ],
      products: [
        offer('basic', 'Cofre de orbes', TOKEN, 7),
        offer('pokemon', 'Cofre de Pokémon', TOKEN, 7),
        offer('special-common', 'Cofre especial común', price('ball-poke', 'Poké Ball', 5), 1, { missing: 12 }),
        offer('special-rare', 'Cofre especial raro', price('ball-ultra', 'Ultra Ball', 5), 0, { missing: 1, blocked: 'covered' }),
        offer('ball-super', 'Super Ball', price('ball-poke', 'Poké Ball', 3), 3),
      ],
    };
  });

  async function start() {
    render(<Harness start="/shop" />);
    await screen.findByRole('list', { name: 'Cofres' });
  }

  it('IN-13, IN-22: lo que se tiene y los productos en tres grupos, con qué dan y su precio', async () => {
    await start();
    expect(subtitles.filter(Boolean)).toEqual(['Tienda']);
    expect(list('Lo que tienes')).toEqual(['7 tokens', '9 Poké Ball', '0 Super Ball']);
    expect(list('Cofres')).toEqual([
      'Cofre de orbesDe 1 a 3 orbes1 tokenComprarComprar todo (7)',
      'Cofre de PokémonDe 1 a 3 Pokémon1 tokenComprarComprar todo (7)',
    ]);
    expect(list('Cofres especiales')).toEqual([
      'Cofre especial común1 Pokémon que te faltaTe faltan 125 Poké BallComprarComprar todo (1)',
      'Cofre especial raro1 Pokémon que te faltaTus cofres sin abrir ya cubren los que te faltan5 Ultra BallComprarComprar todo (0)',
    ]);
    expect(list('Canjear balls')).toEqual(['Super Ball1 Super Ball3 Poké BallCanjearCanjear todo (3)']);
  });

  it('IN-23, IN-24: «Comprar» compra uno, avisa, actualiza los números y ofrece abrirlo', async () => {
    await start();
    expect(screen.queryByRole('link', { name: 'Abrir cofres' })).toBeNull();
    fireEvent.click(button('Comprar: Cofre de Pokémon'));
    expect(button('Comprar: Cofre de orbes').disabled).toBe(true);
    await waitFor(() => expect(list('Lo que tienes')[0]).toBe('1 token'));
    expect(buys().map((c) => [c.url, c.body])).toEqual([[`${BASE}/shop/pokemon/buy`, { quantity: 1 }]]);
    expect(notices).toEqual([{ text: 'Comprado: Cofre de Pokémon ×1', kind: undefined }]);
    expect(screen.getByRole('link', { name: 'Abrir cofres' }).getAttribute('href')).toBe('#/apps/lootboxes');
  });

  it('IN-23: «Comprar todo» pide confirmación y Esc o «Cancelar» no compran nada', async () => {
    await start();
    fireEvent.click(button('Comprar todo (7): Cofre de orbes'));
    const dialog = screen.getByRole('alertdialog', { name: 'Comprar todo' });
    expect(dialog.textContent).toContain('Se gastarán 7 tokens. Recibirás 7 × Cofre de orbes.');
    fireEvent.keyDown(dialog, { key: 'Escape' });
    expect(screen.queryByRole('alertdialog')).toBeNull();
    fireEvent.click(button('Comprar todo (7): Cofre de orbes'));
    fireEvent.click(button('Cancelar'));
    expect(buys()).toHaveLength(0);

    fireEvent.click(button('Comprar todo (7): Cofre de orbes'));
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Comprar todo' }));
    await waitFor(() => expect(buys()).toHaveLength(1));
    expect(buys()[0].body).toEqual({ quantity: 7 });
  });

  it('IN-23: el canje dice «Canjear» y no ofrece abrir cofres', async () => {
    await start();
    fireEvent.click(button('Canjear todo (3): Super Ball'));
    const dialog = screen.getByRole('alertdialog', { name: 'Canjear todo' });
    expect(dialog.textContent).toContain('Se gastarán 9 Poké Ball. Recibirás 3 × Super Ball.');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Canjear todo' }));
    await waitFor(() => expect(notices).toEqual([{ text: 'Canjeado: Super Ball ×3', kind: undefined }]));
    expect(screen.queryByRole('link', { name: 'Abrir cofres' })).toBeNull();
  });

  it('IN-24: si la compra falla, avisa y vuelve a pedir la Tienda', async () => {
    failBuy = true;
    await start();
    fireEvent.click(button('Comprar: Cofre de orbes'));
    await waitFor(() => expect(notices).toEqual([{ text: 'No tienes suficiente', kind: 'error' }]));
    await waitFor(() => expect(server.callsTo('GET', `${BASE}/shop`)).toHaveLength(2));
  });

  it('IN-23, IN-25: sin poder comprar, los botones están desactivados y se dice por qué', async () => {
    shop.products = [
      offer('special-common', 'Cofre especial común', price('ball-poke', 'Poké Ball', 5), 0, { missing: 0, blocked: 'complete' }),
      offer('special-epic', 'Cofre especial épico', price('ball-luxury', 'Lujo Ball', 5), 0, { missing: 1 }),
      offer('special-rare', 'Cofre especial raro', price('ball-ultra', 'Ultra Ball', 5), 0, { blocked: 'pokedex_missing' }),
    ];
    render(<Harness start="/shop" />);
    await screen.findByText('Ya tienes todos los de esta rareza');
    expect(screen.getByText('Te falta 1')).toBeTruthy();
    expect(screen.getByText('Falta descargar la Pokédex en Lootboxes')).toBeTruthy();
    for (const name of ['común', 'épico', 'raro']) {
      expect(button(`Comprar: Cofre especial ${name}`).disabled).toBe(true);
      expect(button(`Comprar todo (0): Cofre especial ${name}`).disabled).toBe(true);
    }
  });
});
