/** Tipos y ayudas de «Registrar trabajo» (RT-10 a RT-45). */

export type EntryStatus = 'pending' | 'running' | 'done' | 'failed' | 'unknown';

/** RT-11 */
export interface Entry {
  id: number;
  ticket: string;
  timeSpent: string;
  date: string;
  comment: string | null;
  status: EntryStatus;
  message: string | null;
  createdAt: string;
  updatedAt: string;
}

/** RT-02 */
export interface ConfigView {
  siteUrl: string | null;
  missing: string[];
}

/** RT-23 */
export interface ExtensionStatus {
  lastSeen: string | null;
  connected: boolean;
}

/** RT-42 */
export const STATUS_LABELS: Record<EntryStatus, string> = {
  pending: 'Pendiente',
  running: 'Registrando',
  done: 'Registrado',
  failed: 'Error',
  unknown: 'Desconocido',
};

/** RT-42: la lista se sigue pidiendo mientras alguno espera a la extensión. */
export function waiting(entries: Entry[]): boolean {
  return entries.some((e) => e.status === 'pending' || e.status === 'running');
}

/** RT-41: el día local como AAAA-MM-DD. */
export function todayIso(now: Date = new Date()): string {
  const two = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())}`;
}

/** RT-42: AAAA-MM-DD como DD/MM/AAAA. */
export function shownDate(iso: string): string {
  const [y, m, d] = iso.split('-');
  return `${d}/${m}/${y}`;
}

/** RT-44: una fecha ISO como día y hora locales. */
export function shownMoment(iso: string): string {
  const d = new Date(iso);
  const two = (n: number) => String(n).padStart(2, '0');
  return `${two(d.getDate())}/${two(d.getMonth() + 1)}/${d.getFullYear()} ${two(d.getHours())}:${two(d.getMinutes())}`;
}

/** RT-43: la clave de /new?ticket=<clave>, o null si la subruta no es esa. */
export function ticketOfPath(path: string): string | null {
  if (path !== '/new' && !path.startsWith('/new?')) return null;
  const query = path.slice('/new'.length).replace(/^\?/, '');
  return new URLSearchParams(query).get('ticket')?.trim() ?? '';
}

/** RT-24: el zip en Base64 como fichero que se descarga con su nombre. */
export function downloadBase64(filename: string, content: string): void {
  const binary = atob(content);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  const url = URL.createObjectURL(new Blob([bytes], { type: 'application/zip' }));
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}

export function errorMessage(e: unknown): string {
  return e instanceof Error ? e.message : 'Error inesperado';
}
