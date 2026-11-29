import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useMemo, useState } from 'react';
import { counts, ticketOfPath, todayIso, waiting, type ConfigView, type Entry, type ExtensionStatus } from '../apps/worklog/types';
import { WorklogApp } from '../apps/worklog/WorklogApp';
import { createAppApi } from '../platform/appApi';
import { installFakeServer, resetShell, type Call, type FakeServer } from './fakeServer';
import { InApp, testContext } from './miniApp';

/** RT-40 a RT-45: la interfaz de «Registrar trabajo», con su API simulada. No contacta con Jira. Datos inventados (S-31). */

const BASE = '/api/apps/worklog';
const SITE = 'https://empresa-inventada.atlassian.net';

let server: FakeServer;
let config: ConfigView;
let entries: Entry[];
let status: ExtensionStatus;
let nextId: number;
let navigations: { path: string; replace: boolean }[];
let notices: string[];

function entry(partial: Partial<Entry> & { id: number }): Entry {
  return {
    batchId: null,
    ticket: 'PA-7',
    timeSpent: '1h 30m',
    date: '2026-11-28',
    comment: null,
    status: 'pending',
    message: null,
    createdAt: '2026-11-29T10:00:00Z',
    updatedAt: '2026-11-29T10:00:00Z',
    ...partial,
  };
}

function route(call: Call): { status?: number; body?: unknown } | undefined {
  const path = call.url.slice(BASE.length);
  if (path === '/config') {
    if (call.method === 'PUT') {
      const site = (call.body as { siteUrl: string | null }).siteUrl;
      if (site !== null && !/^https:\/\/[a-z0-9-]+\.atlassian\.net$/.test(site)) {
        return {
          status: 400,
          body: { code: 'invalid_config', message: '«Sitio» debe ser https://<sitio>.atlassian.net, sin ruta ni parámetros', details: { field: 'siteUrl' } },
        };
      }
      config = { siteUrl: site, missing: site ? [] : ['siteUrl'] };
    }
    return { body: config };
  }
  if (path === '/extension/status') return { body: status };
  if (path === '/extension/package') return { body: { filename: 'cajonsastre-registrar-trabajo.zip', content: btoa('PK-zip') } };
  // El servidor responde 204; el fetch simulado no admite un 204 con cuerpo.
  if (path === '/extension/key') return { status: 200, body: {} };
  if (path === '/entries' && call.method === 'GET') return { body: { entries } };
  if (path === '/entries' && call.method === 'POST') {
    const b = call.body as { ticket: string; timeSpent: string; date: string; comment: string | null };
    if (!/^[A-Za-z][A-Za-z0-9_]+-[1-9][0-9]*$/.test(b.ticket.trim())) {
      return { status: 400, body: { code: 'invalid_entry', message: '«Ticket» debe ser una clave de Jira, como ABC-123', details: { field: 'ticket' } } };
    }
    if (b.timeSpent.trim() === '') {
      return { status: 400, body: { code: 'invalid_entry', message: '«Tiempo» debe ser como 1h 30m, 45m o 1d 2h, y mayor que cero', details: { field: 'timeSpent' } } };
    }
    const created = entry({ id: nextId++, ticket: b.ticket.trim().toUpperCase(), timeSpent: b.timeSpent, date: b.date, comment: b.comment });
    entries = [created, ...entries];
    return { status: 201, body: created };
  }
  const del = /^\/entries\/(\d+)$/.exec(path);
  if (del && call.method === 'DELETE') {
    entries = entries.filter((e) => e.id !== Number(del[1]));
    return { status: 200, body: {} };
  }
  // RT-17 simulado: cada línea con «MAL» es un error; las demás, <ticket> <tiempo> <fecha> [<comentario>].
  if (path === '/batches') {
    const lines = (call.body as { text: string }).text.split('\n');
    const errors = lines.flatMap((l, i) => (l.includes('MAL') ? [{ line: i + 1, message: '«Ticket» debe ser una clave de Jira, como ABC-123' }] : []));
    if (errors.length > 0) {
      return { status: 400, body: { code: 'invalid_batch', message: `Hay ${errors.length} líneas con errores`, details: { lines: errors } } };
    }
    const batchId = 7;
    const created = lines
      .map((l) => l.trim())
      .filter((l) => l !== '' && !l.startsWith('#'))
      .map((l) => {
        const [ticket, time] = l.split(' ');
        return entry({ id: nextId++, batchId, ticket, timeSpent: time, date: '2026-11-03' });
      });
    entries = [...created].reverse().concat(entries);
    return { status: 201, body: { batchId, entries: created } };
  }
  const stop = /^\/batches\/(\d+)\/stop$/.exec(path);
  if (stop) {
    const n = entries.filter((e) => e.batchId === Number(stop[1]) && e.status === 'pending').length;
    entries = entries.map((e) =>
      e.batchId === Number(stop[1]) && e.status === 'pending' ? { ...e, status: 'cancelled', message: 'Lote parado' } : e,
    );
    return { body: { cancelled: n } };
  }
  const retry = /^\/entries\/(\d+)\/retry$/.exec(path);
  if (retry) {
    entries = entries.map((e) => (e.id === Number(retry[1]) ? { ...e, status: 'pending', message: null } : e));
    return { body: entries.find((e) => e.id === Number(retry[1])) };
  }
  return undefined;
}

const api = createAppApi('worklog');

function Harness({ start = '', active = true }: { start?: string; active?: boolean }) {
  const [path, setPath] = useState(start);
  const value = useMemo(
    () =>
      testContext({
        id: 'worklog',
        api,
        path,
        active,
        navigate: (next, options) => {
          navigations.push({ path: next, replace: options?.replace ?? false });
          setPath(next);
        },
        notify: (text) => notices.push(text),
      }),
    [path, active],
  );
  return (
    <InApp value={value}>
      <div data-testid="path">{path}</div>
      <WorklogApp />
    </InApp>
  );
}

const currentPath = () => screen.getByTestId('path').textContent;
const form = () => screen.getByRole('form', { name: 'Registrar trabajo' });
const posts = () => server.callsTo('POST', `${BASE}/entries`).filter((c) => c.url === `${BASE}/entries`);

beforeEach(() => {
  resetShell();
  config = { siteUrl: SITE, missing: [] };
  entries = [];
  status = { lastSeen: '2026-11-29T10:00:00Z', connected: true };
  nextId = 1;
  navigations = [];
  notices = [];
  server = installFakeServer({ appRoutes: route });
});

afterEach(() => {
  vi.useRealTimers();
});

describe('RT-40 secciones', () => {
  it('RT-40: tiene «Registrar», «Registro masivo», «Extensión» y «Conexión», y abre en «Registrar»', async () => {
    render(<Harness />);
    await screen.findByRole('form', { name: 'Registrar trabajo' });
    const tabs = within(screen.getByRole('navigation', { name: 'Secciones' })).getAllByRole('button');
    expect(tabs.map((t) => t.textContent)).toEqual(['Registrar', 'Registro masivo', 'Extensión', 'Conexión']);
    expect((tabs[0]).getAttribute('aria-current')).toBe('page');
  });

  it('RT-40: sin sitio abre en «Conexión» y lo dice', async () => {
    config = { siteUrl: null, missing: ['siteUrl'] };
    render(<Harness />);
    await screen.findByText('Falta el sitio de Jira Cloud.');
    expect(currentPath()).toBe('/connection');
    expect(navigations).toEqual([{ path: '/connection', replace: true }]);
  });
});

describe('RT-41 formulario', () => {
  it('RT-41: crea el registro, avisa y vacía todo salvo la fecha, que nace hoy', async () => {
    render(<Harness />);
    await screen.findByRole('form', { name: 'Registrar trabajo' });
    const date = within(form()).getByLabelText('Fecha') as HTMLInputElement;
    expect(date.value).toBe(todayIso());
    expect(date.max).toBe(todayIso());
    expect((within(form()).getByLabelText('Tiempo')).getAttribute('placeholder')).toBe('1h 30m');

    fireEvent.change(within(form()).getByLabelText('Ticket'), { target: { value: 'pa-7' } });
    fireEvent.change(within(form()).getByLabelText('Tiempo'), { target: { value: '1h 30m' } });
    fireEvent.change(date, { target: { value: '2026-11-28' } });
    fireEvent.change(within(form()).getByLabelText('Comentario (opcional)'), { target: { value: 'Revisión' } });
    fireEvent.click(within(form()).getByRole('button', { name: 'Registrar' }));

    await screen.findByRole('cell', { name: 'PA-7' });
    expect(posts()[0].body).toEqual({ ticket: 'pa-7', timeSpent: '1h 30m', date: '2026-11-28', comment: 'Revisión' });
    expect(notices).toContain('Enviado a la extensión.');
    expect((within(form()).getByLabelText('Ticket') as HTMLInputElement).value).toBe('');
    expect((within(form()).getByLabelText('Tiempo') as HTMLInputElement).value).toBe('');
    expect((within(form()).getByLabelText('Comentario (opcional)') as HTMLTextAreaElement).value).toBe('');
    expect(date.value).toBe('2026-11-28');
  });

  it('RT-41: sin comentario envía null, y el error de un campo se ve junto a él', async () => {
    render(<Harness />);
    await screen.findByRole('form', { name: 'Registrar trabajo' });
    fireEvent.change(within(form()).getByLabelText('Ticket'), { target: { value: 'PA7' } });
    fireEvent.change(within(form()).getByLabelText('Tiempo'), { target: { value: '2h' } });
    fireEvent.click(within(form()).getByRole('button', { name: 'Registrar' }));
    const ticket = within(form()).getByLabelText('Ticket');
    await waitFor(() => expect(ticket.getAttribute('aria-invalid')).toBe('true'));
    expect(document.getElementById(ticket.getAttribute('aria-describedby')!)?.textContent).toBe('«Ticket» debe ser una clave de Jira, como ABC-123');
    expect(posts()[0].body).toMatchObject({ comment: null });
    expect(entries).toEqual([]);
  });

  it('RT-41: si la extensión no está conectada lo dice, con un enlace a «Extensión»', async () => {
    status = { lastSeen: null, connected: false };
    render(<Harness />);
    const notice = await screen.findByText(/La extensión no está conectada: el trabajo se registrará cuando se conecte/);
    fireEvent.click(within(notice).getByRole('button', { name: 'Extensión' }));
    expect(currentPath()).toBe('/extension');
  });
});

describe('RT-42 lista', () => {
  it('RT-42: muestra cada registro con su estado, su mensaje y el enlace al ticket', async () => {
    entries = [
      entry({ id: 4, ticket: 'PA-4', status: 'unknown', message: 'La extensión no respondió: comprueba en Jira si se registró' }),
      entry({ id: 3, ticket: 'PA-3', status: 'failed', message: 'No se encontró «Save» en la página de Jira' }),
      entry({ id: 2, ticket: 'PA-2', status: 'done', comment: 'Notas' }),
      entry({ id: 1, ticket: 'PA-1', status: 'running' }),
    ];
    render(<Harness />);
    const table = await screen.findByRole('table', { name: 'Registros' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((r) => within(r).getAllByRole('cell')[4].textContent)).toEqual([
      'DesconocidoLa extensión no respondió: comprueba en Jira si se registró',
      'ErrorNo se encontró «Save» en la página de Jira',
      'Registrado',
      'Registrando',
    ]);
    expect((within(rows[2]).getByRole('link', { name: 'PA-2' })).getAttribute('href')).toBe(`${SITE}/browse/PA-2`);
    expect(within(rows[2]).getByRole('cell', { name: '28/11/2026' })).toBeTruthy();
    expect(within(rows[2]).getByRole('cell', { name: 'Notas' })).toBeTruthy();
    expect(within(rows[0]).getByRole('button', { name: 'Volver a intentar' })).toBeTruthy();
    expect(within(rows[1]).getByRole('button', { name: 'Volver a intentar' })).toBeTruthy();
    expect(within(rows[2]).queryByRole('button')).toBeNull();
    expect(within(rows[3]).queryByRole('button')).toBeNull();
  });

  it('RT-12: «Cancelar» borra un pendiente', async () => {
    entries = [entry({ id: 1, ticket: 'PA-1', status: 'pending' })];
    render(<Harness />);
    const table = await screen.findByRole('table', { name: 'Registros' });
    fireEvent.click(within(table).getByRole('button', { name: 'Cancelar' }));
    await screen.findByText('Todavía no has registrado trabajo.');
    expect(server.callsTo('DELETE', `${BASE}/entries/1`)).toHaveLength(1);
  });

  it('RT-13: «Volver a intentar» un fallido no pregunta; uno desconocido pide confirmación', async () => {
    entries = [entry({ id: 2, ticket: 'PA-2', status: 'unknown', message: 'x' }), entry({ id: 1, ticket: 'PA-1', status: 'failed', message: 'y' })];
    render(<Harness />);
    const table = await screen.findByRole('table', { name: 'Registros' });
    const rows = within(table).getAllByRole('row').slice(1);
    fireEvent.click(within(rows[1]).getByRole('button', { name: 'Volver a intentar' }));
    await waitFor(() => expect(server.callsTo('POST', `${BASE}/entries/1/retry`)).toHaveLength(1));

    fireEvent.click(within(within(screen.getByRole('table', { name: 'Registros' })).getAllByRole('row')[1]).getByRole('button', { name: 'Volver a intentar' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Volver a intentar' });
    expect(dialog.textContent).toContain('Puede que ya esté en Jira');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancelar' }));
    expect(server.callsTo('POST', `${BASE}/entries/2/retry`)).toHaveLength(0);

    fireEvent.click(within(within(screen.getByRole('table', { name: 'Registros' })).getAllByRole('row')[1]).getByRole('button', { name: 'Volver a intentar' }));
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Volver a intentar' }));
    await waitFor(() => expect(server.callsTo('POST', `${BASE}/entries/2/retry`)).toHaveLength(1));
  });

  it('RT-42: se pide cada 3 s mientras alguno espera y la mini app se ve, y no si no', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    entries = [entry({ id: 1, status: 'pending' })];
    const view = render(<Harness />);
    await screen.findByRole('table', { name: 'Registros' });
    const count = () => server.callsTo('GET', `${BASE}/entries`).length;
    const first = count();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(3100);
    });
    expect(count()).toBe(first + 1);

    entries = [entry({ id: 1, status: 'done' })];
    await act(async () => {
      await vi.advanceTimersByTimeAsync(3100);
    });
    const settled = count();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(9000);
    });
    expect(count()).toBe(settled);

    // Oculta, no pide.
    entries = [entry({ id: 1, status: 'pending' })];
    view.rerender(<Harness active={false} />);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(9000);
    });
    expect(count()).toBe(settled);
  });
});

describe('RT-43 entrada con ticket', () => {
  it('RT-43: /new?ticket= rellena el ticket, pone el foco en «Tiempo» y deja la subruta vacía sin historial', async () => {
    render(<Harness start="/new?ticket=PB-12" />);
    await screen.findByRole('form', { name: 'Registrar trabajo' });
    await waitFor(() => expect((within(form()).getByLabelText('Ticket') as HTMLInputElement).value).toBe('PB-12'));
    expect(document.activeElement).toBe(within(form()).getByLabelText('Tiempo'));
    expect(currentPath()).toBe('');
    expect(navigations).toEqual([{ path: '', replace: true }]);
    expect(posts()).toHaveLength(0);
  });

  it('RT-43: interpreta la subruta de entrada', () => {
    expect(ticketOfPath('/new?ticket=PA-7')).toBe('PA-7');
    expect(ticketOfPath('/new?ticket=PA%2D7')).toBe('PA-7');
    expect(ticketOfPath('/new')).toBe('');
    expect(ticketOfPath('')).toBeNull();
    expect(ticketOfPath('/newer')).toBeNull();
    expect(waiting([entry({ id: 1, status: 'done' })])).toBe(false);
    expect(waiting([entry({ id: 1, status: 'running' })])).toBe(true);
  });
});

describe('RT-44 extensión', () => {
  it('RT-44: dice si está conectada, desde cuándo no, o que nunca se conectó', async () => {
    const view = render(<Harness start="/extension" />);
    await screen.findByText('La extensión está conectada.');
    view.unmount();
    cleanup();
    status = { lastSeen: '2026-11-28T09:05:00Z', connected: false };
    const again = render(<Harness start="/extension" />);
    await screen.findByText(/La extensión no está conectada desde el \d\d\/11\/2026 \d\d:05\./);
    again.unmount();
    cleanup();
    status = { lastSeen: null, connected: false };
    render(<Harness start="/extension" />);
    await screen.findByText('La extensión nunca se ha conectado.');
    expect(screen.getByText(/no lo compartas/)).toBeTruthy();
    expect(screen.getByText(/Cargar descomprimida/)).toBeTruthy();
  });

  it('RT-24, RT-44: «Descargar extensión» guarda el zip con su nombre', async () => {
    const created: Blob[] = [];
    const clicked: string[] = [];
    URL.createObjectURL = vi.fn((b: Blob) => {
      created.push(b);
      return 'blob:zip';
    }) as typeof URL.createObjectURL;
    URL.revokeObjectURL = vi.fn();
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      clicked.push(this.download);
    });
    render(<Harness start="/extension" />);
    fireEvent.click(await screen.findByRole('button', { name: 'Descargar extensión' }));
    await waitFor(() => expect(clicked).toEqual(['cajonsastre-registrar-trabajo.zip']));
    expect(created[0].type).toBe('application/zip');
    expect(new TextDecoder().decode(new Uint8Array(await created[0].arrayBuffer()))).toBe('PK-zip');
    click.mockRestore();
  });

  it('RT-03, RT-44: «Generar otra clave» pide confirmación y después pide descargarla otra vez', async () => {
    render(<Harness start="/extension" />);
    fireEvent.click(await screen.findByRole('button', { name: 'Generar otra clave' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Generar otra clave' });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancelar' }));
    expect(server.callsTo('POST', `${BASE}/extension/key`)).toHaveLength(0);
    fireEvent.click(screen.getByRole('button', { name: 'Generar otra clave' }));
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Generar otra clave' }));
    await waitFor(() => expect(server.callsTo('POST', `${BASE}/extension/key`)).toHaveLength(1));
    expect(notices).toContain('Clave nueva generada: descarga la extensión otra vez.');
  });
});

describe('RT-45 conexión', () => {
  it('RT-45: guarda el sitio, explica que no usa el token y muestra el error junto al campo', async () => {
    config = { siteUrl: null, missing: ['siteUrl'] };
    render(<Harness />);
    const site = await screen.findByLabelText('Sitio');
    expect(screen.getByText(/no usa el token/)).toBeTruthy();
    fireEvent.change(site, { target: { value: 'https://example.com/x' } });
    fireEvent.click(screen.getByRole('button', { name: 'Guardar' }));
    await waitFor(() => expect(site.getAttribute('aria-invalid')).toBe('true'));
    expect(document.getElementById(site.getAttribute('aria-describedby')!)?.textContent).toBe('«Sitio» debe ser https://<sitio>.atlassian.net, sin ruta ni parámetros');
    fireEvent.change(site, { target: { value: ` ${SITE} ` } });
    fireEvent.click(screen.getByRole('button', { name: 'Guardar' }));
    await waitFor(() => expect(notices).toContain('Sitio guardado.'));
    expect(server.callsTo('PUT', `${BASE}/config`).at(-1)?.body).toEqual({ siteUrl: SITE });
    expect(screen.queryByText('Falta el sitio de Jira Cloud.')).toBeNull();
  });
});

describe('RT-46, RT-47 registro masivo', () => {
  const batchForm = () => screen.getByRole('form', { name: 'Registro masivo' });
  const textBox = () => within(batchForm()).getByRole('textbox') as HTMLTextAreaElement;

  it('RT-46: con errores lista cada línea y no crea nada; el texto se queda como estaba', async () => {
    render(<Harness start="/batch" />);
    await screen.findByRole('form', { name: 'Registro masivo' });
    const text = 'AT-1 1h 03/nov/26\nMAL 1h 03/nov/26\n# nota\nMAL otra';
    fireEvent.change(textBox(), { target: { value: text } });
    fireEvent.click(within(batchForm()).getByRole('button', { name: 'Registrar lote' }));
    const alert = await within(batchForm()).findByRole('alert');
    expect(alert.textContent).toContain('Hay 2 líneas con errores');
    expect(within(alert).getAllByRole('listitem').map((li) => li.textContent)).toEqual([
      'Línea 2: «Ticket» debe ser una clave de Jira, como ABC-123',
      'Línea 4: «Ticket» debe ser una clave de Jira, como ABC-123',
    ]);
    expect(textBox().value).toBe(text);
    expect(entries).toEqual([]);
  });

  it('RT-46: crea el lote, avisa, vacía el cuadro y lo recuerda al cambiar de sección', async () => {
    render(<Harness start="/batch" />);
    await screen.findByRole('form', { name: 'Registro masivo' });
    expect(textBox().placeholder).toContain('AT-2 2h 30m 04/nov/26');
    fireEvent.change(textBox(), { target: { value: 'AT-1 1h 03/nov/26' } });
    // Se recuerda: al volver a la sección sigue ahí.
    fireEvent.click(screen.getByRole('button', { name: 'Registrar' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Registro masivo' }));
    await waitFor(() => expect(textBox().value).toBe('AT-1 1h 03/nov/26'));

    fireEvent.change(textBox(), { target: { value: '# Semana\nAT-1 1h 03/nov/26 Notas\n\nAT-2 2h 04/nov/26' } });
    fireEvent.click(within(batchForm()).getByRole('button', { name: 'Registrar lote' }));
    const table = await screen.findByRole('table', { name: 'Registros del lote 7' });
    expect(notices).toContain('Lote 7 en cola: 2 registros');
    expect(textBox().value).toBe('');
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((r) => within(r).getAllByRole('cell')[0].textContent)).toEqual(['AT-1', 'AT-2']);
    expect(rows.map((r) => within(r).getAllByRole('cell')[4].textContent)).toEqual(['En cola', 'En cola']);
    expect(screen.getByRole('region', { name: 'Lote 7' }).textContent).toContain('En cola: 2');
  });

  it('RT-47: «Parar lote» pide confirmación y deja cancelados los que siguen en cola', async () => {
    render(<Harness start="/batch" />);
    await screen.findByRole('form', { name: 'Registro masivo' });
    fireEvent.change(textBox(), { target: { value: 'AT-1 1h 03/nov/26\nAT-2 1h 03/nov/26\nAT-3 1h 03/nov/26' } });
    fireEvent.click(within(batchForm()).getByRole('button', { name: 'Registrar lote' }));
    await screen.findByRole('table', { name: 'Registros del lote 7' });
    entries = entries.map((e) => (e.ticket === 'AT-1' ? { ...e, status: 'running' } : e));

    fireEvent.click(screen.getByRole('button', { name: 'Parar lote' }));
    // Antes de preguntar se pide la lista, para contar los que siguen en cola de verdad.
    const dialog = await screen.findByRole('alertdialog', { name: 'Parar lote' });
    expect(dialog.textContent).toContain('Los 2 registros que siguen en cola pasarán a «Cancelado»');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancelar' }));
    expect(server.callsTo('POST', `${BASE}/batches/7/stop`)).toHaveLength(0);

    fireEvent.click(screen.getByRole('button', { name: 'Parar lote' }));
    fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: 'Parar lote' }));
    await waitFor(() => expect(notices).toContain('Lote 7 parado: 2 cancelados'));
    const table = screen.getByRole('table', { name: 'Registros del lote 7' });
    await waitFor(() =>
      expect(within(table).getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell')[4].textContent)).toEqual([
        'Registrando',
        'CanceladoLote parado',
        'CanceladoLote parado',
      ]),
    );
    expect(screen.queryByRole('button', { name: 'Parar lote' })).toBeNull();
  });

  it('RT-47: el recuento por estado', () => {
    expect(
      counts([entry({ id: 1, status: 'done' }), entry({ id: 2, status: 'done' }), entry({ id: 3, status: 'cancelled' })]),
    ).toEqual([
      { status: 'done', label: 'Registrado', count: 2 },
      { status: 'cancelled', label: 'Cancelado', count: 1 },
    ]);
  });
});
