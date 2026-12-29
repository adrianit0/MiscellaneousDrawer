import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useMemo } from 'react';
import { LootboxesApp } from '../apps/lootboxes/LootboxesApp';
import {
  best,
  confirmLabel,
  ITEM_MS,
  KINDS,
  SHAKE_MS,
  summarize,
  SUMMARY_MS,
  type Chest,
  type Opened,
} from '../apps/lootboxes/types';
import { createAppApi } from '../platform/appApi';
import { installFakeServer, resetShell, type Call, type FakeServer } from './fakeServer';
import { InApp, testContext } from './miniApp';

/** LB-20 a LB-42: la interfaz de «Lootboxes», con su API simulada. Datos inventados. */

const BASE = '/api/apps/lootboxes';
const WHITE = { id: 'orb-white', name: 'Orbe blanco', rarity: 'common' };
const GREEN = { id: 'orb-green', name: 'Orbe verde', rarity: 'uncommon' };
const GOLD = { id: 'orb-gold', name: 'Orbe dorado', rarity: 'legendary' };
const SPRITE = 'data:image/png;base64,AAAA';
const CREATURE = { id: 'pokemon-025', name: 'Criatura 25', rarity: 'rare', number: 25, sprite: SPRITE };
const REPEATED = { ...WHITE, duplicateOf: 'Criatura 10' };
const BALL = { id: 'ball-ultra', name: 'Ultra Ball', rarity: 'rare' };

interface Backend {
  chests: Chest[];
  rewards: Record<string, Opened['items']>;
  failOpen: boolean;
  failList: boolean;
  pokedex: boolean;
  failDownload: boolean;
}

let server: FakeServer;
let backend: Backend;
let notices: { text: string; kind: string | undefined }[];
let reduce: boolean;

function route(call: Call): { status?: number; body?: unknown } | undefined {
  const path = call.url.slice(BASE.length);
  if (path === '/chests' && call.method === 'GET') {
    if (backend.failList) return { status: 500, body: { code: 'internal_error', message: 'Error interno', details: null } };
    return { body: { chests: backend.chests, pokedex: backend.pokedex } };
  }
  if (path === '/pokedex/download' && call.method === 'POST') {
    if (backend.failDownload) {
      return { status: 502, body: { code: 'pokeapi_unreachable', message: 'No hay contacto con PokéAPI', details: null } };
    }
    backend.pokedex = true;
    return { body: { pokedex: true } };
  }
  if (backend.failOpen && call.method === 'POST') {
    return { status: 409, body: { code: 'chest_opened', message: 'El cofre ya está abierto', details: null } };
  }
  if (path === '/chests/open-all' && call.method === 'POST') {
    const { kind } = call.body as { kind: string };
    const opened = backend.chests
      .filter((c) => c.kind === kind)
      .map((c) => ({ chest: c.id, items: backend.rewards[c.id] ?? [WHITE] }));
    backend.chests = backend.chests.filter((c) => c.kind !== kind);
    return { body: { opened } };
  }
  const match = /^\/chests\/([^/]+)\/open$/.exec(path);
  if (match && call.method === 'POST') {
    const id = decodeURIComponent(match[1]);
    backend.chests = backend.chests.filter((c) => c.id !== id);
    return { body: { chest: id, items: backend.rewards[id] ?? [WHITE] } };
  }
  return undefined;
}

const api = createAppApi('lootboxes');

function Harness({ active = true }: { active?: boolean }) {
  const value = useMemo(
    () => testContext({ id: 'lootboxes', api, active, notify: (text, kind) => notices.push({ text, kind }) }),
    [active],
  );
  return (
    <InApp value={value}>
      <LootboxesApp />
    </InApp>
  );
}

const button = (name: string | RegExp) => screen.getByRole('button', { name }) as HTMLButtonElement;
const rewards = (name = 'Recompensas') =>
  within(screen.getByRole('list', { name }))
    .getAllByRole('listitem')
    .map((li) => li.textContent);
const opens = () => server.calls.filter((c) => c.method === 'POST');

beforeEach(() => {
  resetShell();
  notices = [];
  reduce = false;
  window.matchMedia = ((query: string) => ({
    matches: reduce && query.includes('reduce'),
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  })) as unknown as typeof window.matchMedia;
  backend = {
    chests: [
      { id: 'c1', kind: 'basic' },
      { id: 'c2', kind: 'basic' },
      { id: 'c3', kind: 'basic' },
    ],
    rewards: { c1: [WHITE, GOLD], c2: [GREEN], c3: [WHITE, WHITE, GREEN] },
    failOpen: false,
    failList: false,
    pokedex: true,
    failDownload: false,
  };
  server = installFakeServer({ appRoutes: route });
});

describe('LB-20 pantalla', () => {
  it('LB-20: dice cuántos cofres hay y ofrece «Abrir» y «Abrir todos (N)»', async () => {
    render(<Harness />);
    expect(await screen.findByRole('heading', { name: '3 cofres para abrir' })).toBeTruthy();
    expect(button('Abrir').disabled).toBe(false);
    expect(button('Abrir todos (3)').disabled).toBe(false);
  });

  it('LB-20: sin cofres, lo dice y desactiva los botones', async () => {
    backend.chests = [];
    render(<Harness />);
    expect(await screen.findByText(/No hay cofres para abrir\. Se compran con tokens en la Tienda del inventario\./)).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Ir a la Tienda' }).getAttribute('href')).toBe('#/apps/inventory/shop');
    expect(screen.queryByRole('group', { name: 'Tipo de cofre' })).toBeNull();
    expect(button('Abrir').disabled).toBe(true);
    expect(button('Abrir todos (0)').disabled).toBe(true);
  });

  it('LB-27: un fallo al cargar se dice con «Reintentar»', async () => {
    backend.failList = true;
    render(<Harness />);
    expect((await screen.findByRole('alert')).textContent).toContain('Error interno');
    backend.failList = false;
    fireEvent.click(button('Reintentar'));
    expect(await screen.findByRole('heading', { name: '3 cofres para abrir' })).toBeTruthy();
  });

  it('LB-27: vuelve a pedir los cofres al mostrarse de nuevo', async () => {
    const view = render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    view.rerender(<Harness active={false} />);
    backend.chests = [{ id: 'c9', kind: 'basic' }];
    view.rerender(<Harness active />);
    expect(await screen.findByRole('heading', { name: '1 cofre para abrir' })).toBeTruthy();
    expect(server.callsTo('GET', `${BASE}/chests`)).toHaveLength(2);
  });
});

describe('LB-21 y LB-22 abrir un cofre', () => {
  it('LB-21, LB-22: abre el más antiguo y las recompensas aparecen solas en menos de 3 s', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(opens()).toHaveLength(1));
    expect(opens()[0].url).toBe(`${BASE}/chests/c1/open`);
    // Mientras dura la animación, no se puede abrir otro.
    expect(await screen.findByText('Pulsa para saltar la animación')).toBeTruthy();
    expect(button('Abrir').disabled).toBe(true);

    await waitFor(() => expect(rewards()).toEqual(['Orbe blancoComún', 'Orbe doradoLegendario']), { timeout: 3000 });
    expect(screen.queryByText('Pulsa para saltar la animación')).toBeNull();
    expect(screen.getByRole('heading', { name: '2 cofres para abrir' })).toBeTruthy();
    expect(button('Abrir').disabled).toBe(false);
  });

  it('LB-22: pulsar el cofre salta al resultado', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    fireEvent.click(button('Abrir'));
    await screen.findByText('Pulsa para saltar la animación');
    fireEvent.click(screen.getByTestId('stage'));
    expect(rewards()).toEqual(['Orbe blancoComún', 'Orbe doradoLegendario']);
  });

  it.each(['Enter', ' ', 'Escape'])('LB-22: la tecla «%s» salta al resultado', async (key) => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    fireEvent.click(button('Abrir'));
    await screen.findByText('Pulsa para saltar la animación');
    fireEvent.keyDown(document.body, { key });
    expect(rewards()).toEqual(['Orbe blancoComún', 'Orbe doradoLegendario']);
  });

  it('LB-22: la animación dura 3 s como mucho y el resumen 2 s', () => {
    expect(SHAKE_MS + 3 * ITEM_MS).toBeLessThanOrEqual(3000);
    expect(SUMMARY_MS).toBeLessThanOrEqual(2000);
  });

  it('LB-22: el destello toma el color de la mejor rareza', () => {
    expect(best([WHITE, GOLD, GREEN])).toBe('legendary');
    expect(best([WHITE])).toBe('common');
  });

  it('LB-24: con menos movimiento no hay animación', async () => {
    reduce = true;
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(rewards()).toEqual(['Orbe blancoComún', 'Orbe doradoLegendario']));
    expect(screen.queryByText('Pulsa para saltar la animación')).toBeNull();
  });

  it('LB-21: si falla, avisa del error, recarga y no anima', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    backend.failOpen = true;
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(notices).toEqual([{ text: 'El cofre ya está abierto', kind: 'error' }]));
    expect(screen.queryByText('Pulsa para saltar la animación')).toBeNull();
    expect(screen.queryByRole('list', { name: 'Recompensas' })).toBeNull();
    await waitFor(() => expect(server.callsTo('GET', `${BASE}/chests`)).toHaveLength(2));
  });

  it('LB-25, LB-26: el resultado se queda, dice la rareza con texto y enlaza al inventario', async () => {
    reduce = true;
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(rewards()).toHaveLength(2));
    expect(screen.getByText('Legendario')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Ver inventario' }).getAttribute('href')).toBe('#/apps/inventory');
  });
});

describe('LB-23 abrir todos', () => {
  it('LB-23: pide confirmación y Esc o «Cancelar» no abren nada', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    fireEvent.click(button('Abrir todos (3)'));
    const dialog = screen.getByRole('alertdialog', { name: 'Abrir todos los cofres' });
    expect(dialog.textContent).toContain('Se abrirán 3 cofres de orbes.');
    fireEvent.keyDown(dialog, { key: 'Escape' });
    expect(screen.queryByRole('alertdialog')).toBeNull();
    fireEvent.click(button('Abrir todos (3)'));
    fireEvent.click(button('Cancelar'));
    expect(opens()).toHaveLength(0);
  });

  it('LB-23: los abre todos y resume cuántos de cada objeto, del mejor al peor', async () => {
    render(<Harness />);
    await screen.findByRole('heading', { name: '3 cofres para abrir' });
    fireEvent.click(button('Abrir todos (3)'));
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Abrir todos' }));
    await waitFor(() => expect(opens()).toHaveLength(1));
    expect(opens()[0].url).toBe(`${BASE}/chests/open-all`);
    expect(opens()[0].body).toEqual({ kind: 'basic' });
    await screen.findByText('Pulsa para saltar la animación');
    act(() => fireEvent.click(screen.getByTestId('stage')));
    expect(screen.getByRole('heading', { name: 'Has abierto 3 cofres' })).toBeTruthy();
    expect(rewards('Resumen')).toEqual(['Orbe doradoLegendario×1', 'Orbe verdePoco común×2', 'Orbe blancoComún×3']);
    expect(screen.getByRole('heading', { name: 'No hay cofres para abrir' })).toBeTruthy();
  });

  it('LB-23: el resumen ordena por rareza y nombre', () => {
    const list = summarize([
      { chest: 'a', items: [WHITE, GREEN] },
      { chest: 'b', items: [GREEN, GOLD] },
    ]);
    expect(list.map((e) => `${e.item.id}×${e.count}`)).toEqual(['orb-gold×1', 'orb-green×2', 'orb-white×1']);
  });
});

describe('LB-28 a LB-42 tipos de cofre', () => {
  const radio = (name: string) => screen.getByRole('radio', { name }) as HTMLInputElement;
  const radios = () => screen.getAllByRole('radio').map((r) => r.closest('label')?.textContent);
  const link = (name: string) => screen.getByRole('link', { name }).getAttribute('href');

  beforeEach(() => {
    reduce = true;
    backend.chests = [
      { id: 'e1', kind: 'special-epic' },
      { id: 'p1', kind: 'pokemon' },
      { id: 'b1', kind: 'basic' },
      { id: 'p2', kind: 'pokemon' },
    ];
    backend.rewards = { p1: [CREATURE, REPEATED], p2: [{ ...BALL, duplicateOf: 'Criatura 25' }], e1: [CREATURE], b1: [GREEN] };
  });

  async function start(kind?: string) {
    if (kind) server.appStates.lootboxes = { kind };
    render(<Harness />);
    await screen.findByRole('heading', { name: '4 cofres para abrir' });
  }

  it('LB-28: una opción por cada tipo que hay, con cuántos, y el cofre dibujado cambia con la elegida', async () => {
    await start();
    expect(radios()).toEqual(['Orbes ×1', 'Pokémon ×2', 'Especial épico ×1']);
    expect(radio('Orbes ×1').checked).toBe(true);
    expect(screen.getByTestId('chest').dataset.kind).toBe('basic');
    fireEvent.click(radio('Especial épico ×1'));
    expect(radio('Especial épico ×1').checked).toBe(true);
    expect(screen.getByTestId('chest').dataset.kind).toBe('special-epic');
    fireEvent.click(radio('Pokémon ×2'));
    expect(button('Abrir todos (2)')).toBeTruthy();
  });

  it('LB-28: recuerda el último tipo elegido y, si no quedan, elige el primero', async () => {
    await start('special-epic');
    await waitFor(() => expect(radio('Especial épico ×1').checked).toBe(true));
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(radios()).toEqual(['Orbes ×1', 'Pokémon ×2']));
    expect(radio('Orbes ×1').checked).toBe(true);
    // LB-25: con el resultado a la vista sigue dibujado el que se abrió.
    expect(screen.getByTestId('chest').dataset.kind).toBe('special-epic');
  });

  it('LB-21: «Abrir» abre el más antiguo del tipo elegido', async () => {
    await start('pokemon');
    await waitFor(() => expect(radio('Pokémon ×2').checked).toBe(true));
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(opens()).toHaveLength(1));
    expect(opens()[0].url).toBe(`${BASE}/chests/p1/open`);
  });

  it('LB-41: sin la Pokédex solo se abren los de orbes hasta descargarla', async () => {
    backend.pokedex = false;
    await start();
    expect(screen.getByText(/Se descarga una sola vez de PokéAPI/)).toBeTruthy();
    expect(button('Abrir').disabled).toBe(false);
    for (const name of ['Pokémon ×2', 'Especial épico ×1']) {
      fireEvent.click(radio(name));
      expect(button('Abrir').disabled).toBe(true);
      expect(button(/^Abrir todos/).disabled).toBe(true);
    }

    fireEvent.click(button('Descargar la Pokédex'));
    expect(button('Descargando…').disabled).toBe(true);
    await waitFor(() => expect(button('Abrir').disabled).toBe(false));
    expect(server.callsTo('POST', `${BASE}/pokedex/download`)).toHaveLength(1);
    expect(screen.queryByText(/Se descarga una sola vez de PokéAPI/)).toBeNull();
  });

  it('LB-41: si la descarga falla, avisa y se puede repetir', async () => {
    backend.pokedex = false;
    backend.failDownload = true;
    await start();
    fireEvent.click(button('Descargar la Pokédex'));
    await waitFor(() => expect(notices).toEqual([{ text: 'No hay contacto con PokéAPI', kind: 'error' }]));
    expect(button('Descargar la Pokédex').disabled).toBe(false);
  });

  it('LB-42: muestra el Pokémon con su sprite y su número, y el repetido como orbe', async () => {
    await start('pokemon');
    await waitFor(() => expect(radio('Pokémon ×2').checked).toBe(true));
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(rewards()).toEqual(['Criatura 25RaroN.º 025', 'Orbe blancoComúnCriatura 10 repetido']));
    const images = screen.getByRole('list', { name: 'Recompensas' }).querySelectorAll('img');
    expect([...images].map((i) => i.getAttribute('src'))).toEqual([SPRITE]);
    // LB-25
    expect(link('Ver Pokédex')).toBe('#/apps/inventory/pokedex');
    expect(screen.queryByRole('link', { name: 'Ver inventario' })).toBeNull();
  });

  it('LB-23, LB-42: «Abrir todos» abre solo los del tipo y dice que los orbes y las balls son de repetidos', async () => {
    await start('pokemon');
    await waitFor(() => expect(radio('Pokémon ×2').checked).toBe(true));
    fireEvent.click(button('Abrir todos (2)'));
    const dialog = screen.getByRole('alertdialog');
    expect(dialog.textContent).toContain('Se abrirán 2 cofres de Pokémon.');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Abrir todos' }));
    await waitFor(() =>
      expect(rewards('Resumen')).toEqual(['Criatura 25RaroN.º 025×1', 'Ultra BallRaro×1', 'Orbe blancoComún×1']),
    );
    expect(opens()[0].body).toEqual({ kind: 'pokemon' });
    expect(screen.getByRole('list', { name: 'Resumen' }).querySelector('[data-ball="ball-ultra"]')).toBeTruthy();
    expect(screen.getByText('Los orbes y las balls son de Pokémon repetidos.')).toBeTruthy();
    expect(screen.getByRole('heading', { name: '2 cofres para abrir' })).toBeTruthy();
  });

  it('LB-40, LB-42: un especial sin nada que falte devuelve las balls y lo dice', async () => {
    backend.rewards.e1 = Array(5).fill({ id: 'ball-luxury', name: 'Lujo Ball', rarity: 'epic' });
    await start('special-epic');
    await waitFor(() => expect(radio('Especial épico ×1').checked).toBe(true));
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(rewards()).toEqual(Array(5).fill('Lujo BallÉpico')));
    expect(screen.getByText('Ya tenías todos los Pokémon de esa rareza: recuperas las balls.')).toBeTruthy();
  });

  it('LB-39, LB-42: un especial que da su Pokémon no habla de balls', async () => {
    await start('special-epic');
    await waitFor(() => expect(radio('Especial épico ×1').checked).toBe(true));
    fireEvent.click(button('Abrir'));
    await waitFor(() => expect(rewards()).toEqual(['Criatura 25RaroN.º 025']));
    expect(screen.queryByText(/recuperas las balls/)).toBeNull();
  });

  it('LB-23: dice en plural cada tipo de cofre', () => {
    const labels = KINDS.map((k) => `${confirmLabel(1, k)} ${confirmLabel(2, k)}`);
    expect(labels[0]).toBe('Se abrirá 1 cofre de orbes. Se abrirán 2 cofres de orbes.');
    expect(labels[3]).toBe('Se abrirá 1 cofre especial poco común. Se abrirán 2 cofres especiales poco comunes.');
    expect(labels[6]).toBe('Se abrirá 1 cofre especial legendario. Se abrirán 2 cofres especiales legendarios.');
  });

  it('LB-28: el tipo no se puede cambiar durante la animación', async () => {
    reduce = false;
    await start();
    fireEvent.click(button('Abrir'));
    await screen.findByText('Pulsa para saltar la animación');
    expect((screen.getByRole('group', { name: 'Tipo de cofre' }) as HTMLFieldSetElement).disabled).toBe(true);
    fireEvent.click(screen.getByTestId('stage'));
    expect((screen.getByRole('group', { name: 'Tipo de cofre' }) as HTMLFieldSetElement).disabled).toBe(false);
  });
});
