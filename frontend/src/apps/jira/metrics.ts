/** Métricas de flujo de «Tableros Jira» (JR-91 a JR-95, ADR-0041): las cifras salen de los tickets ya filtrados. */
import type { BoardMetrics, FlowIssue } from './types';

/** JR-91: un día, de 24 horas. */
export const DAY = 24 * 60 * 60 * 1000;

/** JR-91: el valor central de la lista ordenada o, con un número par de valores, la media de los dos centrales. */
export function median(values: readonly number[]): number {
  const sorted = [...values].sort((a, b) => a - b);
  const middle = Math.floor(sorted.length / 2);
  return sorted.length % 2 === 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
}

/** JR-91: el valor en la posición ⌈0,85 × n⌉ de la lista ordenada, contando desde 1. */
export function percentile85(values: readonly number[]): number {
  const sorted = [...values].sort((a, b) => a - b);
  return sorted[Math.max(Math.ceil(0.85 * sorted.length), 1) - 1];
}

/** JR-91: días con un decimal y coma decimal: «4,5 días», «1,0 día». */
export function formatDays(days: number): string {
  const text = days.toLocaleString('es-ES', { minimumFractionDigits: 1, maximumFractionDigits: 1, useGrouping: false });
  return `${text} ${text === '1,0' ? 'día' : 'días'}`;
}

/** JR-93: un número con un decimal y coma decimal. */
export const formatOne = (n: number) =>
  n.toLocaleString('es-ES', { minimumFractionDigits: 1, maximumFractionDigits: 1, useGrouping: false });

/** JR-92: una cifra en días, o null si no hay ningún ticket. */
export interface Summary {
  median: number;
  p85: number;
  count: number;
}

function summary(days: number[]): Summary | null {
  return days.length === 0 ? null : { median: median(days), p85: percentile85(days), count: days.length };
}

/** JR-93: una semana del periodo, con su primer instante y sus terminados. */
export interface Week {
  start: Date;
  count: number;
}

/** JR-94: una fila del tiempo en cada columna; median null si ningún terminado estuvo en ella. */
export interface ColumnTime {
  name: string;
  median: number | null;
  count: number;
}

/** JR-95: un ticket en curso. */
export interface Aging {
  issue: FlowIssue;
  column: string;
  daysInProgress: number;
  daysInColumn: number;
  /** Más días en curso que el percentil 85 del ciclo. */
  over: boolean;
}

export interface FlowMetrics {
  lead: Summary | null;
  cycle: Summary | null;
  weeks: Week[];
  total: number;
  perWeek: number;
  columns: ColumnTime[];
  aging: Aging[];
}

export const NO_COLUMN = 'Sin columna';

const time = (iso: string | null) => (iso === null ? NaN : new Date(iso).getTime());

/** JR-91: si el ticket está en una columna de trabajo. */
export function isWorking(issue: FlowIssue, data: BoardMetrics): boolean {
  const last = data.columns.length - 1;
  return data.startColumn !== null && issue.column >= data.startColumn && issue.column < last;
}

/** JR-91 a JR-95: las métricas de los tickets (ya filtrados) de una consulta. */
export function flowMetrics(data: BoardMetrics, issues: readonly FlowIssue[]): FlowMetrics {
  const done = issues.filter((i) => i.doneAt !== null);
  const now = time(data.fetchedAt);
  const from = time(data.from);

  // JR-92
  const lead = summary(
    done.flatMap((i) => {
      const days = (time(i.doneAt) - time(i.created)) / DAY;
      return Number.isFinite(days) ? [Math.max(days, 0)] : [];
    }),
  );
  const cycle = summary(
    done.flatMap((i) => (i.startedAt === null ? [] : [Math.max((time(i.doneAt) - time(i.startedAt)) / DAY, 0)])),
  );

  // JR-93: semanas desde from; la última llega hasta fetchedAt incluido.
  const weeks: Week[] = Array.from({ length: data.weeks }, (_, i) => ({ start: new Date(from + 7 * i * DAY), count: 0 }));
  for (const issue of done) {
    const at = time(issue.doneAt);
    if (at < from || at > now) continue;
    const index = Math.min(Math.floor((at - from) / (7 * DAY)), data.weeks - 1);
    weeks[index].count++;
  }
  const total = weeks.reduce((n, w) => n + w.count, 0);

  // JR-94: todas las columnas salvo la final, y «Sin columna» si alguno pasó tiempo fuera.
  const columnTime = (name: string, millis: number[]): ColumnTime => {
    const spent = millis.filter((m) => m > 0).map((m) => m / DAY);
    return { name, median: spent.length === 0 ? null : median(spent), count: spent.length };
  };
  const columns = data.columns
    .slice(0, -1)
    .map((name, index) => columnTime(name, done.map((i) => i.timeInColumns[index] ?? 0)));
  if (done.some((i) => i.outsideColumns > 0)) {
    columns.push(columnTime(NO_COLUMN, done.map((i) => i.outsideColumns)));
  }

  // JR-95: del que empezó antes al que empezó después.
  const aging = issues
    .filter((i) => isWorking(i, data))
    .map((issue) => {
      const started = time(issue.startedAt ?? issue.enteredAt);
      const daysInProgress = Math.max((now - started) / DAY, 0);
      return {
        issue,
        started,
        column: data.columns[issue.column] ?? '',
        daysInProgress,
        daysInColumn: Math.max((now - time(issue.enteredAt)) / DAY, 0),
        over: cycle !== null && daysInProgress > cycle.p85,
      };
    })
    .sort((a, b) => a.started - b.started)
    .map(({ started: _, ...row }) => row);

  return { lead, cycle, weeks, total, perWeek: total / data.weeks, columns, aging };
}
