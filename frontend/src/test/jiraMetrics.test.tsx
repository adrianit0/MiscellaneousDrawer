import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useMemo, useState } from 'react';
import type { SavedFilter } from '../apps/jira/filters';
import { JiraApp } from '../apps/jira/JiraApp';
import { DAY, flowMetrics, formatDays, median, NO_COLUMN, percentile85 } from '../apps/jira/metrics';
import type { Board, BoardMetrics, ConfigView, FlowIssue } from '../apps/jira/types';
import { createAppApi } from '../platform/appApi';
import { installFakeServer, resetShell, type Call, type FakeServer } from './fakeServer';
import { InApp, testContext } from './miniApp';

/** JR-14, JR-33, JR-90 a JR-96: las métricas de flujo de «Tableros Jira», con su API simulada. Datos inventados (S-31). */

const BASE = '/api/apps/jira';
const CONFIG: ConfigView = {
  siteUrl: 'https://empresa-inventada.atlassian.net',
  email: 'persona@example.test',
  tokenSet: true,
  customerField: null,
  missing: [],
};

const st = (project: string, id: string, name: string) => ({ project, id, name, color: 'gray' as const });

/** To do, In progress (la de inicio), Testing y Closed. */
const BOARD: Board = {
  id: 1,
  name: 'Equipo',
  projects: ['PA', 'PB'],
  columns: [
    { name: 'To do', statuses: [st('PA', '10001', 'start'), st('PB', '20001', 'created')], start: false },
    { name: 'In progress', statuses: [st('PA', '10002', 'doing'), st('PB', '20003', 'inprogress')], start: true },
    { name: 'Testing', statuses: [st('PA', '10003', 'testing'), st('PB', '10003', 'testing')], start: false },
    { name: 'Closed', statuses: [st('PA', '10004', 'finished'), st('PB', '20005', 'closed')], start: false },
  ],
  priorities: [],
  groupChildren: false,
};

const flow = (key: string, extra: Partial<FlowIssue>): FlowIssue => ({
  key,
  summary: `Resumen de ${key}`,
  project: key.split('-')[0],
  status: 'finished',
  assignee: null,
  priority: null,
  created: null,
  updated: '2026-11-22T10:00:00Z',
  type: null,
  column: 3,
  doneAt: null,
  startedAt: null,
  enteredAt: '2026-11-20T10:00:00Z',
  timeInColumns: [0, 0, 0, 0],
  outsideColumns: 0,
  ...extra,
});

/**
 * Tres terminados y dos en curso. Entrega: 19, 10 y 6 días; ciclo: 10 y 5 días. Semanas desde el 26/10: 1, 0, 0 y 2
 * terminados. En curso: PA-3 lleva 20 días (más que el p85 del ciclo, 10) y PB-2, 2.
 */
const ISSUES: FlowIssue[] = [
  flow('PA-1', {
    assignee: 'Ana',
    created: '2026-11-01T10:00:00.000+0000',
    startedAt: '2026-11-10T10:00:00Z',
    doneAt: '2026-11-20T10:00:00Z',
    timeInColumns: [9 * DAY, 6 * DAY, 4 * DAY, 3 * DAY],
  }),
  flow('PA-2', {
    assignee: 'Luis',
    created: '2026-10-20T10:00:00Z',
    doneAt: '2026-10-30T10:00:00Z',
    timeInColumns: [10 * DAY, 0, 0, 24 * DAY],
  }),
  flow('PB-1', {
    assignee: 'Luis',
    created: '2026-11-10T10:00:00Z',
    startedAt: '2026-11-11T10:00:00Z',
    doneAt: '2026-11-16T10:00:00Z',
    timeInColumns: [1 * DAY, 2 * DAY, 1 * DAY, 7 * DAY],
    outsideColumns: 1 * DAY,
  }),
  flow('PA-3', {
    assignee: 'Ana',
    status: 'doing',
    column: 1,
    created: '2026-11-01T10:00:00Z',
    startedAt: '2026-11-03T10:00:00Z',
    enteredAt: '2026-11-20T10:00:00Z',
  }),
  flow('PB-2', {
    status: 'testing',
    column: 2,
    created: '2026-11-20T10:00:00Z',
    startedAt: '2026-11-21T10:00:00Z',
    enteredAt: '2026-11-22T10:00:00Z',
  }),
];

const metricsOf = (weeks: number, extra: Partial<BoardMetrics> = {}): BoardMetrics => ({
  board: { id: 1, name: 'Equipo' },
  weeks,
  from: new Date(Date.parse('2026-11-23T10:00:00Z') - weeks * 7 * DAY).toISOString(),
  fetchedAt: '2026-11-23T10:00:00Z',
  truncated: false,
  columns: BOARD.columns.map((c) => c.name),
  startColumn: 1,
  issues: ISSUES,
  ...extra,
});

/** JR-49: los tickets de Ana. */
const ANA: SavedFilter = {
  id: 5,
  name: 'De Ana',
  statuses: null,
  priorities: null,
  assignees: { mode: 'include', values: ['Ana'], none: false },
  created: null,
  updated: null,
};

interface Backend {
  boards: Board[];
  filters: SavedFilter[];
  metrics: Record<string, BoardMetrics>;
  fail: boolean;
}

let server: FakeServer;
let backend: Backend;

function route(call: Call): { status?: number; body?: unknown } | undefined {
  const path = call.url.slice(BASE.length);
  if (path === '/gestask/tickets') return { body: { tickets: [] } };
  if (path === '/config') return { body: CONFIG };
  if (path === '/boards' && call.method === 'GET') return { body: { boards: backend.boards } };
  if (path === '/filters') return { body: { filters: backend.filters } };
  if (path === '/priorities') return { body: { priorities: [] } };
  if (/^\/projects\/[^/]+\/statuses$/.test(path)) return { body: { statuses: [] } };
  const one = /^\/boards\/(\d+)$/.exec(path);
  if (one && call.method === 'PUT') {
    const saved = { id: Number(one[1]), ...(call.body as Omit<Board, 'id'>) };
    backend.boards = backend.boards.map((b) => (b.id === saved.id ? saved : b));
    return { body: saved };
  }
  const m = /^\/boards\/(\d+)\/metrics\?weeks=(\d+)$/.exec(path);
  if (m) {
    if (backend.fail) {
      backend.fail = false;
      return { status: 502, body: { code: 'jira_unreachable', message: 'No hay contacto con Jira', details: null } };
    }
    return { body: backend.metrics[m[2]] ?? metricsOf(Number(m[2]), { issues: [] }) };
  }
  if (/^\/boards\/\d+\/issues$/.test(path)) {
    return { body: { board: { id: 1, name: 'Equipo' }, columns: [], fetchedAt: '2026-11-23T10:00:00Z', truncated: false, missingStatuses: [] } };
  }
  return undefined;
}

const api = createAppApi('jira');

function Harness({ start }: { start: string }) {
  const [path, setPath] = useState(start);
  const value = useMemo(
    () => testContext({ id: 'jira', api, active: true, path, navigate: (next) => setPath(next) }),
    [path],
  );
  return (
    <InApp value={value}>
      <div data-testid="path">{path}</div>
      <JiraApp />
    </InApp>
  );
}

const metricCalls = () => server.callsTo('GET', `${BASE}/boards/`).filter((c) => c.url.includes('/metrics?'));
const currentPath = () => screen.getByTestId('path').textContent;
const region = (name: string) => screen.getByRole('region', { name });

async function openMetrics() {
  render(<Harness start="/metrics" />);
  await screen.findByRole('region', { name: 'Entrega' });
}

beforeEach(() => {
  resetShell();
  backend = { boards: [BOARD], filters: [ANA], metrics: { '4': metricsOf(4), '12': metricsOf(12) }, fail: false };
  server = installFakeServer({ appRoutes: route });
});

describe('JR-91 cálculos', () => {
  it('JR-91: la mediana es el valor central o la media de los dos centrales, y el percentil 85, el de la posición ⌈0,85 × n⌉', () => {
    expect(median([3, 1, 2])).toBe(2);
    expect(median([4, 1, 3, 2])).toBe(2.5);
    expect(percentile85([1])).toBe(1);
    expect(percentile85([5, 1, 3])).toBe(5);
    expect(percentile85([1, 2, 3, 4, 5, 6, 7, 8, 9, 10])).toBe(9);
    expect(percentile85([1, 2, 3, 4, 5, 6])).toBe(6);
  });

  it('JR-91: los días llevan un decimal y coma decimal', () => {
    expect(formatDays(4.46)).toBe('4,5 días');
    expect(formatDays(1)).toBe('1,0 día');
    expect(formatDays(0.04)).toBe('0,0 días');
    expect(formatDays(1234.5)).toBe('1234,5 días');
  });

  it('JR-92 JR-93 JR-94 JR-95: entrega, ciclo, semanas, columnas y envejecimiento', () => {
    const m = flowMetrics(metricsOf(4), ISSUES);
    expect(m.lead).toEqual({ median: 10, p85: 19, count: 3 });
    expect(m.cycle).toEqual({ median: 7.5, p85: 10, count: 2 });
    // La semana del 16/11 empieza justo cuando se cerró PB-1: va en ella, no en la anterior.
    expect(m.weeks.map((w) => w.count)).toEqual([1, 0, 0, 2]);
    expect(m.weeks[0].start.toISOString()).toBe('2026-10-26T10:00:00.000Z');
    expect(m.total).toBe(3);
    expect(m.perWeek).toBe(0.75);
    expect(m.columns).toEqual([
      { name: 'To do', median: 9, count: 3 },
      { name: 'In progress', median: 4, count: 2 },
      { name: 'Testing', median: 2.5, count: 2 },
      { name: NO_COLUMN, median: 1, count: 1 },
    ]);
    expect(m.aging.map((a) => [a.issue.key, a.column, a.daysInProgress, a.daysInColumn, a.over])).toEqual([
      ['PA-3', 'In progress', 20, 3, true],
      ['PB-2', 'Testing', 2, 1, false],
    ]);
  });

  it('JR-93: un cierre en el último instante va en la última semana', () => {
    const m = flowMetrics(metricsOf(2), [flow('PA-9', { created: '2026-11-20T10:00:00Z', doneAt: '2026-11-23T10:00:00Z' })]);
    expect(m.weeks.map((w) => w.count)).toEqual([0, 1]);
  });

  it('JR-92 JR-94 JR-95: sin terminados no hay cifras, ni marca en el envejecimiento', () => {
    const m = flowMetrics(metricsOf(4), ISSUES.filter((i) => i.doneAt === null));
    expect(m.lead).toBeNull();
    expect(m.cycle).toBeNull();
    expect(m.columns.map((c) => c.median)).toEqual([null, null, null]);
    expect(m.aging.every((a) => !a.over)).toBe(true);
  });
});

describe('JR-90 a JR-96 la sección «Métricas»', () => {
  it('JR-30 JR-90 JR-92 JR-93 JR-94 JR-95: muestra las cuatro partes del tablero elegido', async () => {
    await openMetrics();
    expect(screen.getByRole('button', { name: 'Métricas' }).getAttribute('aria-current')).toBe('page');
    expect(metricCalls().map((c) => c.url)).toEqual([`${BASE}/boards/1/metrics?weeks=4`]);
    expect((screen.getByLabelText('Periodo') as HTMLSelectElement).value).toBe('4');

    const lead = region('Entrega');
    expect(within(lead).getByText('10,0 días')).toBeTruthy();
    expect(within(lead).getByText('19,0 días')).toBeTruthy();
    expect(within(lead).getByText('3 tickets')).toBeTruthy();
    const cycle = region('Ciclo');
    expect(within(cycle).getByText('7,5 días')).toBeTruthy();
    expect(within(cycle).getByText('10,0 días')).toBeTruthy();
    expect(within(cycle).getByText('2 tickets')).toBeTruthy();

    const weeks = within(region('Rendimiento')).getByRole('list', { name: 'Terminados por semana' });
    expect(within(weeks).getAllByRole('listitem').map((li) => li.textContent)).toEqual([
      '126/10',
      '002/11',
      '009/11',
      '216/11',
    ]);
    expect(region('Rendimiento').textContent).toContain('0,8 por semana');

    const rows = within(region('Tiempo en cada columna')).getAllByRole('row').slice(1);
    expect(rows.map((r) => [...r.querySelectorAll('th, td')].slice(0, 3).map((c) => c.textContent))).toEqual([
      ['To do', '9,0 días', '3'],
      ['In progress', '4,0 días', '2'],
      ['Testing', '2,5 días', '2'],
      ['Sin columna', '1,0 día', '1'],
    ]);

    const aging = within(region('Envejecimiento')).getAllByRole('row').slice(1);
    expect(aging.map((r) => r.querySelector('td')?.textContent)).toEqual(['PA-3', 'PB-2']);
    expect(aging[0].getAttribute('data-over')).toBe('true');
    expect(aging[0].textContent).toContain('Más que el 85 % de los ciclos');
    expect(aging[1].textContent).toContain('Sin asignar');
    expect(aging[1].getAttribute('data-over')).toBeNull();
  });

  it('JR-91: el filtro guardado activo cambia las cifras sin consultar Jira', async () => {
    await openMetrics();
    fireEvent.click(screen.getByRole('button', { name: 'De Ana' }));
    await waitFor(() => expect(within(region('Entrega')).getByText('1 ticket')).toBeTruthy());
    expect(within(region('Entrega')).getAllByText('19,0 días')).toHaveLength(2);
    expect(within(region('Envejecimiento')).getAllByRole('row')).toHaveLength(2);
    expect(metricCalls()).toHaveLength(1);
  });

  it('JR-96: cambiar de periodo consulta una vez y volver al anterior no consulta', async () => {
    await openMetrics();
    fireEvent.change(screen.getByLabelText('Periodo'), { target: { value: '12' } });
    await waitFor(() => expect(metricCalls()).toHaveLength(2));
    expect(metricCalls()[1].url).toBe(`${BASE}/boards/1/metrics?weeks=12`);
    await waitFor(() =>
      expect(within(region('Rendimiento')).getByRole('list', { name: 'Terminados por semana' }).children).toHaveLength(12),
    );
    fireEvent.change(screen.getByLabelText('Periodo'), { target: { value: '4' } });
    await waitFor(() =>
      expect(within(region('Rendimiento')).getByRole('list', { name: 'Terminados por semana' }).children).toHaveLength(4),
    );
    expect(metricCalls()).toHaveLength(2);

    // «Actualizar» sí consulta; volver a «Tableros» y a «Métricas», no.
    fireEvent.click(screen.getByRole('button', { name: 'Actualizar' }));
    await waitFor(() => expect(metricCalls()).toHaveLength(3));
    fireEvent.click(screen.getByRole('button', { name: 'Tableros' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Métricas' }));
    await screen.findByRole('region', { name: 'Entrega' });
    expect(metricCalls()).toHaveLength(3);
  });

  it('JR-90: un error se muestra con «Reintentar», y con truncated se avisa', async () => {
    backend.fail = true;
    backend.metrics['4'] = metricsOf(4, { truncated: true });
    render(<Harness start="/metrics" />);
    expect(await screen.findByText('No hay contacto con Jira')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Reintentar' }));
    await screen.findByRole('region', { name: 'Entrega' });
    expect(screen.getByText('Se calculan con los 1000 tickets más recientes.')).toBeTruthy();
  });

  it('JR-92 JR-95: sin columna de inicio, el ciclo y el envejecimiento piden marcarla', async () => {
    backend.metrics['4'] = metricsOf(4, { startColumn: null, issues: ISSUES.map((i) => ({ ...i, startedAt: null })) });
    await openMetrics();
    expect(within(region('Entrega')).getByText('3 tickets')).toBeTruthy();
    expect(within(region('Ciclo')).getByText('Marca en el editor la columna en la que empieza el trabajo')).toBeTruthy();
    expect(within(region('Envejecimiento')).getByText('Marca en el editor la columna en la que empieza el trabajo')).toBeTruthy();
    fireEvent.click(within(region('Ciclo')).getByRole('button', { name: 'Revisar el tablero' }));
    expect(currentPath()).toBe('/boards/1');
  });

  it('JR-95: sin tickets en curso lo dice, y la clave abre el detalle en «Tableros»', async () => {
    await openMetrics();
    fireEvent.click(within(region('Envejecimiento')).getByRole('button', { name: 'PA-3' }));
    expect(currentPath()).toBe('/ticket/PA-3');

    backend.metrics['12'] = metricsOf(12, { issues: ISSUES.filter((i) => i.doneAt !== null) });
    fireEvent.click(screen.getByRole('button', { name: 'Métricas' }));
    fireEvent.change(await screen.findByLabelText('Periodo'), { target: { value: '12' } });
    await waitFor(() => expect(within(region('Envejecimiento')).getByText('No hay tickets en curso')).toBeTruthy());
  });
});

describe('JR-33 columna de inicio en el editor', () => {
  it('JR-14 JR-33: una sola columna de inicio, nunca la final, y se desmarca si pasa a serlo', async () => {
    render(<Harness start="/boards/1" />);
    await screen.findByRole('form', { name: 'Editar Equipo' });
    const boxes = () => screen.getAllByLabelText('Aquí empieza el trabajo') as HTMLInputElement[];
    // Cuatro columnas: la final no tiene casilla.
    expect(boxes()).toHaveLength(3);
    expect(boxes().map((b) => b.checked)).toEqual([false, true, false]);

    fireEvent.click(boxes()[2]);
    expect(boxes().map((b) => b.checked)).toEqual([false, false, true]);

    // Testing baja y pasa a ser la final: se desmarca.
    fireEvent.click(screen.getByRole('button', { name: 'Bajar Testing' }));
    expect(boxes().map((b) => b.checked)).toEqual([false, false, false]);

    fireEvent.click(boxes()[0]);
    fireEvent.click(screen.getByRole('button', { name: 'Guardar' }));
    await waitFor(() => expect(server.callsTo('PUT', `${BASE}/boards/1`)).toHaveLength(1));
    const body = server.callsTo('PUT', `${BASE}/boards/1`)[0].body as Board;
    expect(body.columns.map((c) => [c.name, c.start])).toEqual([
      ['To do', true],
      ['In progress', false],
      ['Closed', false],
      ['Testing', false],
    ]);
  });
});
