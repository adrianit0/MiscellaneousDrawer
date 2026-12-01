/** Tipos de la API de «Seguimiento de PR» (specs/requisitos/prchecks.md). */

/** SP-01 a SP-04: la conexión sin el token. */
export interface ConfigView {
  repositories: string[];
  tokenSet: boolean;
  missing: string[];
}

export const FIELD_LABELS: Record<string, string> = { token: 'Token', repositories: 'Repositorios' };

/** SP-20: las cinco comprobaciones, en su orden. */
export const CHECKS = ['autoReview', 'sonar', 'manualReview', 'qa', 'demo'] as const;
export type Check = (typeof CHECKS)[number];

export const CHECK_LABELS: Record<Check, string> = {
  autoReview: 'CR Automático',
  sonar: 'Sonar',
  manualReview: 'CR Manual',
  qa: 'QA',
  demo: 'Demo',
};

/** SP-20: los cuatro estados, con su color. */
export const STATUSES = ['todo', 'rework', 'done', 'na'] as const;
export type Status = (typeof STATUSES)[number];

export const STATUS_LABELS: Record<Status, string> = {
  todo: 'No hecho',
  rework: 'Requiere trabajo',
  done: 'Completado',
  na: 'No aplica',
};

export type PullState = 'OPEN' | 'MERGED' | 'DECLINED' | 'SUPERSEDED' | 'UNTRACKED' | 'MISSING';

/** SP-44 */
export const STATE_LABELS: Record<PullState, string> = {
  OPEN: 'Abierto',
  MERGED: 'Mezclado',
  DECLINED: 'Rechazado',
  SUPERSEDED: 'Sustituido',
  UNTRACKED: 'Fuera de seguimiento',
  MISSING: 'No encontrado',
};

/** SP-30 */
export interface Pull {
  id: number;
  repository: string;
  number: number;
  title: string;
  sourceBranch: string | null;
  destinationBranch: string | null;
  link: string | null;
  createdOn: string | null;
  state: PullState;
  closedAt: string | null;
  checks: Record<Check, Status>;
  ready: boolean;
}

export interface PullList {
  open: Pull[];
  closed: Pull[];
  refreshedAt: string | null;
  error: string | null;
}

/** SP-22 */
export function isReady(checks: Record<Check, Status>): boolean {
  return CHECKS.every((c) => checks[c] === 'done' || checks[c] === 'na');
}

/** SP-42: la hora de la última actualización. */
export function formatTime(iso: string | null): string {
  if (!iso) return '—';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? '—' : d.toLocaleTimeString('es-ES', { hour: '2-digit', minute: '2-digit' });
}

/** SP-44: la fecha de cierre. */
export function formatDate(iso: string | null): string {
  if (!iso) return '—';
  const d = new Date(iso);
  return Number.isNaN(d.getTime())
    ? '—'
    : d.toLocaleString('es-ES', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}

export function errorMessage(e: unknown): string {
  return e instanceof Error ? e.message : 'Error inesperado';
}
