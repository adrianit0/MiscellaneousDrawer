import type { AppManifest } from './platform/types';

/** S-12, C-08: cabecera propia, distinta de la de LiteDD. */
export const TOKEN_HEADER = 'X-CajonSastre-Token';

/** Error de la API con el cuerpo de A-02. status 0 = sin contacto con el servidor. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details: unknown;

  constructor(status: number, code: string, message: string, details: unknown) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

/** U-07: aviso cuando una petición no llega al servidor. */
let networkFailureListener: (() => void) | null = null;

export function onNetworkFailure(listener: (() => void) | null) {
  networkFailureListener = listener;
}

function networkError(): ApiError {
  networkFailureListener?.();
  return new ApiError(0, 'network', 'No hay contacto con el servidor', null);
}

/** S-12: el token llega en el HTML inicial. */
export function sessionToken(): string {
  return document.querySelector<HTMLMetaElement>('meta[name="cajonsastre-token"]')?.content ?? '';
}

export interface RequestOptions {
  keepalive?: boolean;
}

export async function request<T>(method: string, path: string, body?: unknown, options: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = { [TOKEN_HEADER]: sessionToken() };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  let res: Response;
  try {
    res = await fetch(path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      keepalive: options.keepalive,
    });
  } catch {
    throw networkError();
  }
  const text = await res.text();
  let data: unknown = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = null;
    }
  }
  if (!res.ok) {
    const err = (data ?? {}) as { code?: string; message?: string; details?: unknown };
    throw new ApiError(res.status, err.code ?? 'error', err.message ?? `Error ${res.status}`, err.details ?? null);
  }
  return data as T;
}

/** P-04 */
export type AppStatus = 'planned' | 'available' | 'failed';

/** Una mini app de GET /api/catalog. */
export interface CatalogApp extends AppManifest {
  status: AppStatus;
  /** L-06: mensaje del fallo al arrancar. */
  error: string | null;
}

/** D-05, U-06 */
export interface AppConfig {
  port: number;
  autoShutdownMinutes: number | null;
  /** R-11: null, sin conexión a GitHub. */
  updateRepository: string | null;
  /** P-24: sonido al emitirse una notificación. */
  notificationSound: boolean;
  /** P-24: notificación de escritorio al emitirse una notificación. */
  desktopNotifications: boolean;
}

/** P-21, P-22: una notificación de una mini app, de GET /api/notifications y del canal de eventos (P-23). */
export interface ShellNotification {
  id: number;
  appId: string;
  kind: 'info' | 'success' | 'error';
  title: string;
  text: string | null;
  /** Subruta de la mini app que se abre al pulsarla; null, como estuviera. */
  path: string | null;
  createdAt: string;
}

/** P-25: «En progreso», «Terminado», «Error» y «Cancelado». */
export type ConsoleState = 'running' | 'succeeded' | 'failed' | 'cancelled';

/** P-25, P-27: una consola de una mini app, de GET /api/consoles y del canal de eventos (P-28). Sin sus líneas. */
export interface ShellConsole {
  id: number;
  appId: string;
  name: string;
  state: ConsoleState;
  startedAt: string;
  /** null mientras está en progreso. */
  finishedAt: string | null;
}

/** P-27: GET /api/consoles/{id}?after=N. */
export interface ConsoleLines {
  console: ShellConsole;
  /** Índice de la primera línea devuelta. */
  from: number;
  /** Lo que se pasa como after en la siguiente consulta. */
  next: number;
  lines: string[];
}

export type Settings = Record<string, unknown> & { config?: AppConfig };

/** R-10, R-14: GET /api/update. */
export interface UpdateStatus {
  version: string;
  /** 0 en un JAR compilado a mano (R-06). */
  build: number;
  commit: string;
  available: boolean;
  /** Por qué no está disponible. */
  reason: string | null;
}

/** R-03: una versión publicada, ya verificada por el servidor. */
export interface UpdateRelease {
  build: number;
  version: string;
  commit: string;
  date: string;
  size: number;
  sha256: string;
  commits: string[];
}

/** R-13: POST /api/update/check. */
export interface UpdateCheck {
  newer: boolean;
  latest: UpdateRelease;
}

export const api = {
  /** C-01, U-07: ¿responde CajonSastre? */
  async health(): Promise<boolean> {
    try {
      const res = await fetch('/api/health', { cache: 'no-store' });
      if (!res.ok) return false;
      const body = (await res.json()) as { app?: string };
      return body.app === 'CajonSastre';
    } catch {
      return false;
    }
  },

  /** R-45: build del servidor en marcha; null si no se sabe. */
  async appBuild(): Promise<number | null> {
    try {
      const res = await fetch('/api/health', { cache: 'no-store' });
      if (!res.ok) return null;
      const body = (await res.json()) as { build?: unknown };
      return typeof body.build === 'number' ? body.build : null;
    } catch {
      return null;
    }
  },

  /** U-07: un servidor reiniciado tiene token nuevo; se relee de la página inicial, que es del mismo origen. */
  async refreshToken(): Promise<void> {
    try {
      const res = await fetch('/', { cache: 'no-store' });
      const html = await res.text();
      const token = /<meta name="cajonsastre-token" content="([^"]*)"/.exec(html)?.[1];
      const meta = document.querySelector<HTMLMetaElement>('meta[name="cajonsastre-token"]');
      if (token && meta) meta.content = token;
    } catch {
      // Se reintentará en la próxima pérdida de contacto.
    }
  },

  /** C-05 */
  bye(): Promise<unknown> {
    return request('POST', '/api/presence/bye', undefined, { keepalive: true }).catch(() => null);
  },

  /** C-18, N-18: confirma que esta ventana recibió el evento open de un enlace cajonsastre://. */
  openAck(id: number): Promise<unknown> {
    return request('POST', '/api/open/ack', { id }).catch(() => null);
  },

  /** C-16: abre un enlace externo en el Chrome habitual del usuario, fuera de la ventana. */
  openLink(url: string): Promise<unknown> {
    return request('POST', '/api/open-link', { url });
  },

  /** P-04 */
  async catalog(): Promise<CatalogApp[]> {
    const body = await request<{ apps: CatalogApp[] }>('GET', '/api/catalog');
    return body.apps;
  },

  /** D-04, D-05 */
  settings(): Promise<Settings> {
    return request<Settings>('GET', '/api/settings');
  },

  saveSettings(changes: Settings, options: RequestOptions = {}): Promise<Settings> {
    return request<Settings>('PUT', '/api/settings', changes, options);
  },

  /** P-14 */
  appState(appId: string): Promise<Record<string, unknown>> {
    return request<Record<string, unknown>>('GET', `/api/app-state/${encodeURIComponent(appId)}`);
  },

  saveAppState(appId: string, doc: Record<string, unknown>, options: RequestOptions = {}): Promise<unknown> {
    return request('PUT', `/api/app-state/${encodeURIComponent(appId)}`, doc, options);
  },

  /** P-22: de la más reciente a la más antigua. */
  async notifications(): Promise<ShellNotification[]> {
    const body = await request<{ notifications: ShellNotification[] }>('GET', '/api/notifications');
    return body.notifications;
  },

  /** P-22, N-13: «Limpiar todo». */
  clearNotifications(): Promise<unknown> {
    return request('DELETE', '/api/notifications');
  },

  /** P-27: de la más reciente a la más antigua. */
  async consoles(): Promise<ShellConsole[]> {
    const body = await request<{ consoles: ShellConsole[] }>('GET', '/api/consoles');
    return body.consoles;
  },

  /** P-27: las líneas de una consola desde el índice after. */
  consoleLines(id: number, after: number): Promise<ConsoleLines> {
    return request<ConsoleLines>('GET', `/api/consoles/${id}?after=${after}`);
  },

  /** P-27, N-17: «Limpiar terminadas». Devuelve las que quedan. */
  async clearConsoles(): Promise<ShellConsole[]> {
    const body = await request<{ consoles: ShellConsole[] }>('DELETE', '/api/consoles');
    return body.consoles;
  },

  /** R-10, R-14: no contacta con GitHub. */
  updateStatus(): Promise<UpdateStatus> {
    return request<UpdateStatus>('GET', '/api/update');
  },

  /** R-12, R-13: solo al pulsar «Buscar actualizaciones». */
  checkUpdate(): Promise<UpdateCheck> {
    return request<UpdateCheck>('POST', '/api/update/check');
  },

  /** R-40, R-43 */
  applyUpdate(build: number): Promise<{ restarting: boolean }> {
    return request<{ restarting: boolean }>('POST', '/api/update/apply', { build });
  },
};
