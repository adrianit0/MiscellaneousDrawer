import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useMemo, useState } from 'react';
import { InventoryApp } from '../apps/inventory/InventoryApp';
import { formatDate, type InventoryItem, type PokedexEntry } from '../apps/inventory/types';
import { createAppApi } from '../platform/appApi';
import { installFakeServer, resetShell, type Call, type FakeServer } from './fakeServer';
import { InApp, testContext } from './miniApp';

/** IN-10 a IN-21: la interfaz de «Inventario», con su API simulada. Datos inventados. */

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
let entries: PokedexEntry[];
let subtitles: (string | null)[];
let fail: boolean;

function route(call: Call): { status?: number; body?: unknown } | undefined {
  if (call.url === `${BASE}/items` && call.method === 'GET') {
    if (fail) return { status: 500, body: { code: 'internal_error', message: 'Error interno', details: null } };
    return { body: { items } };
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
    () => testContext({ id: 'inventory', api, active, path, navigate, setSubtitle: (s) => subtitles.push(s) }),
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
  entries = [missing(1), CAUGHT, missing(3)];
  subtitles = [];
  fail = false;
  server = installFakeServer({ appRoutes: route });
});

describe('IN-10 a IN-21 inventario', () => {
  it('IN-10: muestra el total y una tarjeta por objeto, en el orden del servidor, con su rareza y su cantidad', async () => {
    render(<Harness />);
    expect(await screen.findByRole('heading', { name: '13 objetos' })).toBeTruthy();
    const cards = within(screen.getByRole('list', { name: 'Objetos' })).getAllByRole('listitem');
    expect(cards.map((c) => c.textContent?.split('Primero')[0])).toEqual(['Orbe doradoLegendario×1', 'Orbe blancoComún×12']);
  });

  it('IN-12: cada tarjeta lleva la fecha del primero y del último', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '13 objetos' });
    const card = within(screen.getByRole('list', { name: 'Objetos' })).getAllByRole('listitem')[1];
    const expected = `Primero: ${formatDate(WHITE.firstAt)} · Último: ${formatDate(WHITE.lastAt)}`;
    expect(card.getAttribute('title')).toBe(expected);
    expect(card.tabIndex).toBe(0);
    expect(formatDate('2026-01-05T09:07:00')).toBe('05/01/2026 09:07');
  });

  it('IN-11: sin objetos, lo dice y enlaza a «Lootboxes»', async () => {
    items = [];
    render(<Harness />);
    expect(await screen.findByText('Todavía no tienes objetos. Se consiguen abriendo cofres en Lootboxes.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Ir a Lootboxes' }).getAttribute('href')).toBe('#/apps/lootboxes');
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
    expect(screen.queryByRole('list', { name: 'Objetos' })).toBeNull();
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
