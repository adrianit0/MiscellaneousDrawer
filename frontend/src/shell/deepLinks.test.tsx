import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { MockInstance } from 'vitest';
import { useState } from 'react';
import { App } from '../App';
import { useMiniApp } from '../platform';
import { app, installFakeServer, resetShell, type FakeServer } from '../test/fakeServer';
import { ModuleRegistryContext, type ModuleRegistry } from './registry';
import { useUi } from './uiStore';

function Notes() {
  const { path } = useMiniApp();
  const [draft, setDraft] = useState('');
  return (
    <div>
      <h1>Notas de prueba</h1>
      <p>subruta={path || '(raíz)'}</p>
      <input aria-label="borrador" value={draft} onChange={(e) => setDraft(e.target.value)} />
    </div>
  );
}

const registry: ModuleRegistry = { notes: async () => ({ default: { Root: Notes } }) };

let server: FakeServer;
let focus: MockInstance<() => void>;

async function renderApp() {
  render(
    <ModuleRegistryContext.Provider value={registry}>
      <App />
    </ModuleRegistryContext.Provider>,
  );
  await screen.findByRole('searchbox', { name: 'Buscar mini apps' });
  // La ventana ya escucha /api/events.
  await waitFor(() => expect(server.callsTo('GET', '/api/events')).toHaveLength(1));
}

const acks = () => server.callsTo('POST', '/api/open/ack').map((c) => (c.body as { id: unknown }).id);

beforeEach(() => {
  focus = vi.spyOn(window, 'focus').mockImplementation(() => {});
  resetShell();
  server = installFakeServer({
    catalog: [app({ id: 'notes', name: 'Notas', description: 'Notas de prueba' }), app({ id: 'tasks', name: 'Tareas', status: 'planned' })],
  });
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe('N-18 enlaces cajonsastre:// en la ventana abierta', () => {
  it('N-18: abre una mini app cerrada en la subruta del enlace, confirma el evento y toma el foco', async () => {
    await renderApp();
    act(() => server.emit('open', { id: 4, route: '#/apps/notes/detalle?x=Arreglar%20el%20cobro' }));
    expect(await screen.findByText('subruta=/detalle?x=Arreglar el cobro')).toBeTruthy();
    expect(window.location.hash).toBe('#/apps/notes/detalle?x=Arreglar%20el%20cobro');
    expect(acks()).toEqual([4]);
    expect(focus).toHaveBeenCalledTimes(1);
  });

  it('N-18, N-05: una mini app abierta pasa a verse con la nueva subruta y conserva su estado', async () => {
    await renderApp();
    fireEvent.click(screen.getByRole('button', { name: /Notas.*Notas de prueba/ }));
    fireEvent.change(await screen.findByLabelText('borrador'), { target: { value: 'sin guardar' } });
    act(() => {
      window.location.hash = '#/apps/tasks';
      window.dispatchEvent(new HashChangeEvent('hashchange'));
    });
    await screen.findByText(/Llegará en una versión próxima/);

    act(() => server.emit('open', { id: 1, route: '#/apps/notes/ticket/PA-7' }));
    expect(await screen.findByText('subruta=/ticket/PA-7')).toBeTruthy();
    expect((screen.getByLabelText('borrador') as HTMLInputElement).value).toBe('sin guardar');
    expect(document.title).toBe('Notas · Cajón de sastre');
  });

  it('N-18: Inicio, una ruta mal formada y una mini app que no existe', async () => {
    await renderApp();
    act(() => server.emit('open', { id: 1, route: '#/apps/notes' }));
    await screen.findByText('subruta=(raíz)');
    act(() => server.emit('open', { id: 2, route: '#/' }));
    await waitFor(() => expect(window.location.hash).toBe('#/'));
    expect(await screen.findByRole('searchbox', { name: 'Buscar mini apps' })).toBeTruthy();

    act(() => server.emit('open', { id: 3, route: '#/apps/notes' }));
    await screen.findByText('subruta=(raíz)');
    act(() => server.emit('open', { id: 4, route: '#/esto/no/es/una/ruta' }));
    await waitFor(() => expect(window.location.hash).toBe('#/'));

    act(() => server.emit('open', { id: 5, route: '#/apps/no-existe/x' }));
    expect(await screen.findByText('La mini app «no-existe» no existe')).toBeTruthy();
    await waitFor(() => expect(window.location.hash).toBe('#/'));
    expect(acks()).toEqual([1, 2, 3, 4, 5]);
  });

  it('N-18: un evento sin ruta o con datos que no son JSON se ignora', async () => {
    await renderApp();
    const before = window.location.hash;
    act(() => server.emit('open', { id: 7 }));
    act(() => server.emit('open', null));
    act(() => server.emit('open', 'no es un objeto'));
    await waitFor(() => expect(acks()).toEqual([7]));
    expect(window.location.hash).toBe(before);
    expect(focus).not.toHaveBeenCalled();
    expect(screen.getByRole('searchbox', { name: 'Buscar mini apps' })).toBeTruthy();
  });

  it('N-18: cierra la paleta «Ir a…» y los ajustes', async () => {
    await renderApp();
    act(() => useUi.getState().setPaletteOpen(true));
    expect(await screen.findByRole('dialog')).toBeTruthy();
    act(() => server.emit('open', { id: 1, route: '#/apps/notes' }));
    await screen.findByText('subruta=(raíz)');
    expect(useUi.getState().paletteOpen).toBe(false);

    act(() => useUi.getState().setSettingsOpen(true));
    act(() => server.emit('open', { id: 2, route: '#/apps/notes/otra' }));
    await screen.findByText('subruta=/otra');
    expect(useUi.getState().settingsOpen).toBe(false);
  });
});
