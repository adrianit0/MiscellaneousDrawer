import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useMemo, useState } from 'react';
import { vi } from 'vitest';
import { POLL_MS, PrChecksApp } from '../apps/prchecks/PrChecksApp';
import { createAppApi } from '../platform/appApi';
import { CHECKS, STATE_LABELS, STATUS_LABELS, isReady, type ConfigView, type Pull, type PullList } from '../apps/prchecks/types';
import { installFakeServer, resetShell, type Call, type FakeServer } from './fakeServer';
import { InApp, testContext } from './miniApp';

/** SP-40 a SP-45: la interfaz de «Seguimiento de PR», con su API simulada. No contacta con Bitbucket. Datos inventados (S-31). */

const BASE = '/api/apps/prchecks';

const CONFIG: ConfigView = { repositories: ['espacio/demo', 'espacio/otro'], tokenSet: true, missing: [] };
const EMPTY: ConfigView = { repositories: [], tokenSet: false, missing: ['token', 'repositories'] };

const TODO = { autoReview: 'todo', sonar: 'todo', manualReview: 'todo', qa: 'todo', demo: 'todo' } as const;

const ONE: Pull = {
  id: 1,
  repository: 'espacio/demo',
  number: 12,
  title: 'Corrige el cálculo inventado',
  sourceBranch: 'bug/TICKET-0001',
  destinationBranch: 'develop',
  link: 'https://bitbucket.example.test/espacio/demo/pull-requests/12',
  createdOn: '2026-03-08T10:00:00Z',
  state: 'OPEN',
  closedAt: null,
  checks: { ...TODO },
  ready: false,
};
const TWO: Pull = {
  ...ONE,
  id: 2,
  repository: 'espacio/otro',
  number: 3,
  title: 'Arregla la pantalla inventada',
  checks: { autoReview: 'done', sonar: 'done', manualReview: 'na', qa: 'done', demo: 'na' },
  ready: true,
};
const MERGED: Pull = { ...ONE, id: 3, number: 9, title: 'Ya mezclado', state: 'MERGED', closedAt: '2026-03-09T12:30:00Z' };
const UNTRACKED: Pull = { ...ONE, id: 4, number: 10, title: 'De un repositorio quitado', state: 'UNTRACKED', closedAt: '2026-03-09T11:00:00Z' };

interface Backend {
  config: ConfigView;
  list: PullList;
  /** La respuesta a la próxima llamada que no es GET, si falla. */
  fail: { status: number; code: string; message: string; details?: unknown } | null;
  /** Si no es null, el error de Bitbucket de cada actualización. */
  refreshError: string | null;
}

let server: FakeServer;
let backend: Backend;
let notices: { text: string; kind: string | undefined }[];

function route(call: Call): { status?: number; body?: unknown } | undefined {
  const path = call.url.slice(BASE.length);
  if (call.method !== 'GET' && backend.fail) {
    const f = backend.fail;
    backend.fail = null;
    return { status: f.status, body: { code: f.code, message: f.message, details: f.details ?? null } };
  }
  if (path === '/config' && call.method === 'GET') return { body: backend.config };
  if (path === '/config' && call.method === 'PUT') {
    const body = call.body as { token?: string; repositories: string[] };
    const tokenSet = backend.config.tokenSet || typeof body.token === 'string';
    const missing = [...(tokenSet ? [] : ['token']), ...(body.repositories.length ? [] : ['repositories'])];
    backend.config = { repositories: body.repositories, tokenSet, missing };
    return { body: backend.config };
  }
  if (path === '/connection/test') return { body: { ok: true, user: 'Persona Inventada', repositories: backend.config.repositories } };
  if (path === '/pulls') return { body: backend.list };
  if (path === '/refresh') {
    if (backend.refreshError) {
      backend.list = { ...backend.list, error: backend.refreshError };
      return { status: 502, body: { code: 'bitbucket_error', message: backend.refreshError, details: null } };
    }
    backend.list = { ...backend.list, refreshedAt: '2026-03-10T09:05:00Z', error: null };
    return { body: backend.list };
  }
  const check = /^\/pulls\/(\d+)\/checks\/(\w+)$/.exec(path);
  if (check && call.method === 'PUT') {
    const id = Number(check[1]);
    const status = (call.body as { status: string }).status;
    const update = (p: Pull): Pull => {
      if (p.id !== id) return p;
      const checks = { ...p.checks, [check[2]]: status } as Pull['checks'];
      return { ...p, checks, ready: isReady(checks) };
    };
    backend.list = { ...backend.list, open: backend.list.open.map(update), closed: backend.list.closed.map(update) };
    return { body: [...backend.list.open, ...backend.list.closed].find((p) => p.id === id) };
  }
  const closed = /^\/closed\/(\d+)$/.exec(path);
  if (closed && call.method === 'DELETE') {
    backend.list = { ...backend.list, closed: backend.list.closed.filter((p) => p.id !== Number(closed[1])) };
    // El simulador no puede dar un 204 sin cuerpo: el servidor real responde 204.
    return { body: {} };
  }
  if (path === '/closed' && call.method === 'DELETE') {
    const deleted = backend.list.closed.length;
    backend.list = { ...backend.list, closed: [] };
    return { body: { deleted } };
  }
  return undefined;
}

const api = createAppApi('prchecks');

function Harness({ active = true, start = '' }: { active?: boolean; start?: string }) {
  const [path, setPath] = useState(start);
  const value = useMemo(
    () =>
      testContext({
        id: 'prchecks',
        api,
        active,
        path,
        navigate: (next) => setPath(next),
        notify: (text, kind) => notices.push({ text, kind }),
      }),
    [active, path],
  );
  return (
    <InApp value={value}>
      <PrChecksApp />
    </InApp>
  );
}

const button = (name: string | RegExp) => screen.getByRole('button', { name }) as HTMLButtonElement;
const field = (name: string) => screen.getByLabelText(name) as HTMLInputElement;
const select = (name: string) => screen.getByRole('combobox', { name }) as HTMLSelectElement;
const rows = (table: string) => within(screen.getByRole('table', { name: table })).getAllByRole('row').slice(1);
const refreshes = () => server.callsTo('POST', `${BASE}/refresh`);

async function openList() {
  const view = render(<Harness />);
  await screen.findByRole('table', { name: 'PR abiertos' });
  await waitFor(() => expect(refreshes()).toHaveLength(1));
  await waitFor(() => expect(screen.getByRole('status', { name: 'Última actualización' }).textContent).not.toContain('Actualizando'));
  return view;
}

beforeEach(() => {
  resetShell();
  notices = [];
  backend = {
    config: CONFIG,
    list: { open: [ONE, TWO], closed: [MERGED, UNTRACKED], refreshedAt: null, error: null },
    fail: null,
    refreshError: null,
  };
  server = installFakeServer({ appRoutes: route });
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe('SP-40 SP-41 conexión', () => {
  it('SP-40: sin conexión completa abre en «Conexión», lo dice y no pide PR', async () => {
    backend.config = EMPTY;
    render(<Harness />);
    expect(await screen.findByRole('form', { name: 'Conexión' })).toBeTruthy();
    expect(screen.getByText(/Falta configurar: Token, Repositorios/)).toBeTruthy();
    expect(button('Probar conexión').disabled).toBe(true);
    expect(server.callsTo('GET', `${BASE}/pulls`)).toHaveLength(0);
    expect(refreshes()).toHaveLength(0);
  });

  it('SP-41: guarda los repositorios sin líneas en blanco y solo envía el token si se escribe', async () => {
    backend.config = EMPTY;
    render(<Harness />);
    await screen.findByRole('form', { name: 'Conexión' });
    expect(screen.getByText(/Un token de API de tu cuenta Atlassian/).textContent).toContain('read:pullrequest:bitbucket');
    fireEvent.change(field('Token'), { target: { value: ' token-inventado ' } });
    fireEvent.change(field('Repositorios'), { target: { value: ' espacio/demo \n\n espacio/otro\n' } });
    await act(async () => {
      fireEvent.click(button('Guardar'));
    });
    const puts = server.callsTo('PUT', `${BASE}/config`);
    expect(puts[0].body).toEqual({ token: 'token-inventado', repositories: ['espacio/demo', 'espacio/otro'] });
    expect(field('Token').value).toBe('');
    expect(field('Repositorios').value).toBe('espacio/demo\nespacio/otro');
    expect(screen.getByText('Hay un token guardado. Escribe otro para cambiarlo.')).toBeTruthy();
    expect(notices).toContainEqual({ text: 'Conexión guardada.', kind: undefined });

    // Sin escribir el token, no se envía.
    fireEvent.change(field('Repositorios'), { target: { value: 'espacio/demo' } });
    await act(async () => {
      fireEvent.click(button('Guardar'));
    });
    expect(server.callsTo('PUT', `${BASE}/config`)[1].body).toEqual({ repositories: ['espacio/demo'] });
  });

  it('SP-41: un error de formato se muestra junto a su campo, y «Probar conexión» dice el usuario y los repositorios', async () => {
    render(<Harness start="/connection" />);
    await screen.findByRole('form', { name: 'Conexión' });
    backend.fail = { status: 400, code: 'invalid_config', message: '«Repositorios» «mal» no tiene el formato', details: { field: 'repositories' } };
    fireEvent.change(field('Repositorios'), { target: { value: 'mal' } });
    await act(async () => {
      fireEvent.click(button('Guardar'));
    });
    expect(field('Repositorios').getAttribute('aria-invalid')).toBe('true');
    expect(screen.getByRole('alert').textContent).toContain('no tiene el formato');

    fireEvent.change(field('Repositorios'), { target: { value: 'espacio/demo\nespacio/otro' } });
    await act(async () => {
      fireEvent.click(button('Probar conexión'));
    });
    expect(screen.getByText('Conexión correcta como Persona Inventada con espacio/demo, espacio/otro.')).toBeTruthy();
  });
});

describe('SP-42 SP-43 abiertos', () => {
  it('SP-42: al abrirse enseña lo guardado, actualiza, y muestra cada PR con sus cinco comprobaciones en su color', async () => {
    await openList();
    expect(server.callsTo('GET', `${BASE}/pulls`).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByRole('status', { name: 'Última actualización' }).textContent).toMatch(/^Actualizado a las \d\d:\d\d$/);
    const [first, second] = rows('PR abiertos');
    const link = within(first).getByRole('link', { name: ONE.title }) as HTMLAnchorElement;
    expect(link.href).toBe(ONE.link);
    expect(first.textContent).toContain('espacio/demo #12');
    expect(first.textContent).toContain('bug/TICKET-0001 → develop');
    expect(within(screen.getByRole('table', { name: 'PR abiertos' })).getAllByRole('columnheader').map((h) => h.textContent)).toEqual([
      'PR',
      'CR Automático',
      'Sonar',
      'CR Manual',
      'QA',
      'Demo',
    ]);
    const sonar = select('Sonar de espacio/demo #12');
    expect(sonar.value).toBe('todo');
    expect(sonar.getAttribute('data-status')).toBe('todo');
    expect([...sonar.options].map((o) => o.textContent)).toEqual(['No hecho', 'Requiere trabajo', 'Completado', 'No aplica']);
    // SP-22: el que tiene las cinco en verde se marca «Listo» sin cambiar de sitio.
    expect(within(first).queryByText('Listo')).toBeNull();
    expect(within(second).getByText('Listo')).toBeTruthy();
    expect(second.getAttribute('data-ready')).toBe('true');
    expect(button('Abiertos (2)')).toBeTruthy();
  });

  it('SP-42: «Actualizar» lanza otra actualización, y su error se muestra', async () => {
    await openList();
    backend.refreshError = 'No hay contacto con Bitbucket';
    await act(async () => {
      fireEvent.click(button('Actualizar'));
    });
    expect(refreshes()).toHaveLength(2);
    await waitFor(() => expect(screen.getByRole('alert').textContent).toBe('No hay contacto con Bitbucket'));
    // Sigue mostrando lo guardado.
    expect(rows('PR abiertos')).toHaveLength(2);
  });

  it('SP-42: sin ninguna actualización correcta, dice «Sin actualizar todavía» y el error', async () => {
    backend.refreshError = 'El token no es válido o ha caducado';
    render(<Harness />);
    await waitFor(() => expect(refreshes()).toHaveLength(1));
    await waitFor(() => expect(screen.getByRole('alert').textContent).toBe('El token no es válido o ha caducado'));
    expect(screen.getByRole('status', { name: 'Última actualización' }).textContent).toBe('Sin actualizar todavía');
  });

  it('SP-42: sin ninguno, lo dice', async () => {
    backend.list = { ...backend.list, open: [] };
    render(<Harness />);
    expect(await screen.findByText('No tienes PR abiertos en los repositorios configurados.')).toBeTruthy();
  });

  it('SP-43: cambiar un estado lo guarda al momento con su color, y al completar las cinco queda «Listo»', async () => {
    await openList();
    const first = () => rows('PR abiertos')[0];
    for (const [check, status] of [
      ['CR Automático', 'done'],
      ['Sonar', 'done'],
      ['CR Manual', 'done'],
      ['QA', 'rework'],
      ['Demo', 'na'],
    ]) {
      await act(async () => {
        fireEvent.change(select(`${check} de espacio/demo #12`), { target: { value: status } });
      });
    }
    expect(select('QA de espacio/demo #12').getAttribute('data-status')).toBe('rework');
    expect(within(first()).queryByText('Listo')).toBeNull();
    await act(async () => {
      fireEvent.change(select('QA de espacio/demo #12'), { target: { value: 'done' } });
    });
    expect(within(first()).getByText('Listo')).toBeTruthy();
    const puts = server.callsTo('PUT', '').filter((c) => c.url.includes('/checks/'));
    expect(puts.map((c) => `${c.url.slice(BASE.length)} ${(c.body as { status: string }).status}`)).toEqual([
      '/pulls/1/checks/autoReview done',
      '/pulls/1/checks/sonar done',
      '/pulls/1/checks/manualReview done',
      '/pulls/1/checks/qa rework',
      '/pulls/1/checks/demo na',
      '/pulls/1/checks/qa done',
    ]);
  });

  it('SP-43: si no se puede guardar, vuelve al estado anterior y avisa', async () => {
    await openList();
    backend.fail = { status: 404, code: 'not_found', message: 'El PR no existe' };
    await act(async () => {
      fireEvent.change(select('Sonar de espacio/demo #12'), { target: { value: 'done' } });
    });
    expect(select('Sonar de espacio/demo #12').value).toBe('todo');
    expect(notices).toContainEqual({ text: 'El PR no existe', kind: 'error' });
  });
});

describe('SP-44 cerrados', () => {
  it('SP-44: muestra el estado y la fecha de cierre, deja cambiar las marcas y quitar un PR', async () => {
    render(<Harness start="/closed" />);
    await screen.findByRole('table', { name: 'PR cerrados' });
    const [merged, untracked] = rows('PR cerrados');
    expect(merged.textContent).toContain('Mezclado');
    expect(merged.textContent).toMatch(/09\/03\/2026/);
    expect(untracked.textContent).toContain('Fuera de seguimiento');
    await act(async () => {
      fireEvent.change(select('Demo de espacio/demo #9'), { target: { value: 'done' } });
    });
    expect(server.callsTo('PUT', `${BASE}/pulls/3/checks/demo`)).toHaveLength(1);

    await act(async () => {
      fireEvent.click(button('Quitar espacio/demo #9'));
    });
    expect(server.callsTo('DELETE', `${BASE}/closed/3`)).toHaveLength(1);
    expect(rows('PR cerrados')).toHaveLength(1);
  });

  it('SP-44: «Vaciar historial» pide confirmación', async () => {
    render(<Harness start="/closed" />);
    await screen.findByRole('table', { name: 'PR cerrados' });
    fireEvent.click(button('Vaciar historial'));
    fireEvent.click(button('No'));
    expect(server.callsTo('DELETE', `${BASE}/closed`)).toHaveLength(0);
    fireEvent.click(button('Vaciar historial'));
    await act(async () => {
      fireEvent.click(button('Sí, vaciar'));
    });
    expect(server.callsTo('DELETE', `${BASE}/closed`)).toHaveLength(1);
    expect(await screen.findByText('No hay PR cerrados.')).toBeTruthy();
    expect(notices).toContainEqual({ text: 'Historial vaciado.', kind: undefined });
  });

  it('SP-44: los textos de cada estado de cierre y de cada estado de comprobación', () => {
    expect(STATE_LABELS).toEqual({
      OPEN: 'Abierto',
      MERGED: 'Mezclado',
      DECLINED: 'Rechazado',
      SUPERSEDED: 'Sustituido',
      UNTRACKED: 'Fuera de seguimiento',
      MISSING: 'No encontrado',
    });
    expect(STATUS_LABELS).toEqual({ todo: 'No hecho', rework: 'Requiere trabajo', done: 'Completado', na: 'No aplica' });
    expect(CHECKS).toEqual(['autoReview', 'sonar', 'manualReview', 'qa', 'demo']);
  });
});

describe('SP-45 consulta periódica', () => {
  it('SP-45: a la vista vuelve a pedir la lista cada 60 s', async () => {
    const spy = vi.spyOn(globalThis, 'setInterval');
    await openList();
    const call = spy.mock.calls.find((c) => c[1] === POLL_MS);
    expect(POLL_MS).toBe(60_000);
    expect(call).toBeTruthy();
    const before = server.callsTo('GET', `${BASE}/pulls`).length;
    backend.list = { ...backend.list, open: [ONE] };
    await act(async () => {
      (call![0] as () => void)();
    });
    await waitFor(() => expect(rows('PR abiertos')).toHaveLength(1));
    expect(server.callsTo('GET', `${BASE}/pulls`).length).toBe(before + 1);
    expect(refreshes()).toHaveLength(1);
  });

  it('SP-45: oculta no pide nada', async () => {
    render(<Harness active={false} />);
    await act(async () => {
      await new Promise((r) => setTimeout(r, 50));
    });
    expect(server.callsTo('GET', `${BASE}/pulls`)).toHaveLength(0);
    expect(refreshes()).toHaveLength(0);
  });
});
