import backgroundJs from '../../../src/main/resources/apps/worklog/extension/background.js?raw';
import pageJs from '../../../src/main/resources/apps/worklog/extension/page.js?raw';

/**
 * RT-31 a RT-33: la extensión de «Registrar trabajo». El script de la página se prueba sobre una copia del diálogo
 * «Log work», y el service worker con un chrome simulado. No contacta con Jira. Datos inventados (S-31).
 */

type Result = { ok: boolean; message?: string };
type LogWork = (entry: unknown, overrides?: Record<string, unknown>) => Promise<Result>;

const logWork = new Function(`${pageJs}\nreturn logWork;`)() as LogWork;
const FAST = { waitMs: 300, stepMs: 5 };
const ENTRY = { id: 3, ticket: 'PA-7', timeSpent: '1h 30m', date: '2026-11-28', comment: 'Revisión', url: 'https://empresa-inventada.atlassian.net/browse/PA-7' };

interface Page {
  saved: { time: string; date: string; comment: string; adjust: boolean }[];
}

/**
 * Una página de ticket con «⋯», el menú y el diálogo. Guardar con un tiempo sin «h» ni «m» muestra el error de Jira;
 * con uno bueno, cierra el diálogo. Sin menuItem, el menú no tiene «Log work».
 */
function jiraPage({ menuItem = true, saveError = false } = {}): Page {
  const page: Page = { saved: [] };
  document.body.innerHTML = `<header><button aria-label="More actions" id="more">⋯</button></header>`;
  document.getElementById('more')!.addEventListener('click', () => {
    const menu = document.createElement('div');
    menu.setAttribute('role', 'menu');
    menu.innerHTML = menuItem ? `<div role="menuitem"><span>Log work</span></div>` : `<div role="menuitem"><span>Clone</span></div>`;
    document.body.appendChild(menu);
    menu.querySelector('[role="menuitem"]')!.addEventListener('click', () => {
      menu.remove();
      setTimeout(() => openDialog(page, saveError), 20);
    });
  });
  return page;
}

function openDialog(page: Page, saveError: boolean) {
  const dialog = document.createElement('section');
  dialog.setAttribute('role', 'dialog');
  dialog.innerHTML = `
    <h2>Log work</h2>
    <label for="ts">Time spent</label><input id="ts" />
    <label for="dt">Date</label><input id="dt" />
    <label for="cm">Comment</label><textarea id="cm"></textarea>
    <label><input type="radio" name="remaining" id="leave" checked /> Leave estimate unset</label>
    <label for="adj">Adjust remaining automatically</label><input type="radio" name="remaining" id="adj" />
    <div id="ts-error"></div>
    <button type="button">Cancel</button><button type="button">Save</button>`;
  document.body.appendChild(dialog);
  const save = Array.from(dialog.querySelectorAll('button')).find((b) => b.textContent === 'Save')!;
  save.addEventListener('click', () => {
    const value = (id: string) => (dialog.querySelector(`#${id}`) as HTMLInputElement).value;
    page.saved.push({ time: value('ts'), date: value('dt'), comment: value('cm'), adjust: (dialog.querySelector('#adj') as HTMLInputElement).checked });
    if (saveError) {
      setTimeout(() => {
        dialog.querySelector('#ts-error')!.textContent = '  The time spent is   not valid. ';
      }, 10);
    } else {
      setTimeout(() => dialog.remove(), 10);
    }
  });
}

describe('RT-33 script de la página', () => {
  it('RT-33: pulsa «⋯» y «Log work», rellena el diálogo, marca el ajuste y guarda una vez', async () => {
    const page = jiraPage();
    const result = await logWork(ENTRY, FAST);
    expect(result).toEqual({ ok: true });
    expect(page.saved).toEqual([{ time: '1h 30m', date: '28/11/2026', comment: 'Revisión', adjust: true }]);
  });

  it('RT-33: sin comentario no toca el campo, y la fecha sigue el formato de la tabla', async () => {
    const page = jiraPage();
    const result = await logWork({ ...ENTRY, comment: null }, { ...FAST, dateFormat: 'd/MMM/yy' });
    expect(result).toEqual({ ok: true });
    expect(page.saved[0]).toMatchObject({ date: '28/Nov/26', comment: '' });
  });

  it('RT-33: un error de Jira al guardar es el resultado, sin volver a pulsar «Save»', async () => {
    const page = jiraPage({ saveError: true });
    const result = await logWork(ENTRY, FAST);
    expect(result).toEqual({ ok: false, message: 'The time spent is not valid.' });
    expect(page.saved).toHaveLength(1);
  });

  it('RT-33: si un elemento no aparece, lo dice y no guarda', async () => {
    const page = jiraPage({ menuItem: false });
    const result = await logWork(ENTRY, FAST);
    expect(result).toEqual({ ok: false, message: 'No se encontró «Log work» en la página de Jira' });
    expect(page.saved).toHaveLength(0);
    document.body.innerHTML = '<p>Otra página</p>';
    expect(await logWork(ENTRY, FAST)).toEqual({ ok: false, message: 'No se encontró «⋯» (más acciones) en la página de Jira' });
  });
});

// --- El service worker (RT-31, RT-32) ---

interface FakeChrome {
  created: { url: string; active: boolean }[];
  removed: number[];
  injected: unknown[][];
  tabUrl: string | undefined;
  result: Result | null;
  listeners: Record<string, ((...a: unknown[]) => void)[]>;
}

interface Exchange {
  url: string;
  method: string;
  headers: Record<string, string>;
  body: unknown;
}

/** Carga background.js con un chrome, un fetch y un importScripts simulados, y deja que haga lo que haga. */
async function startWorker(queue: unknown[], options: Partial<FakeChrome> = {}) {
  const fake: FakeChrome = { created: [], removed: [], injected: [], tabUrl: ENTRY.url, result: { ok: true }, listeners: {}, ...options };
  const sent: Exchange[] = [];
  const on = (name: string) => ({
    addListener: (f: (...a: unknown[]) => void) => (fake.listeners[name] = [...(fake.listeners[name] ?? []), f]),
    removeListener: (f: (...a: unknown[]) => void) => (fake.listeners[name] = (fake.listeners[name] ?? []).filter((g) => g !== f)),
  });
  const chrome = {
    runtime: { getURL: (p: string) => `chrome-extension://koiljnngnckpcbigmbobbfcooicfhaon/${p}`, onStartup: on('startup'), onInstalled: on('installed') },
    alarms: { create: vi.fn(), onAlarm: on('alarm') },
    tabs: {
      create: async (props: { url: string; active: boolean }) => {
        fake.created.push(props);
        setTimeout(() => fake.listeners.updated?.forEach((f) => f(41, { status: 'complete' })), 5);
        return { id: 41, status: 'loading' };
      },
      get: async () => ({ id: 41, status: 'loading', url: fake.tabUrl }),
      remove: async (id: number) => void fake.removed.push(id),
      onUpdated: on('updated'),
    },
    scripting: {
      executeScript: async (args: { args: unknown[]; func: unknown }) => {
        fake.injected.push(args.args);
        return [{ result: fake.result }];
      },
    },
  };
  const fetch = async (url: string, init: { method?: string; headers?: Record<string, string>; body?: string } = {}) => {
    const call = { url, method: init.method ?? 'GET', headers: init.headers ?? {}, body: init.body ? JSON.parse(init.body) : undefined };
    if (url.endsWith('/config.json')) return new Response(JSON.stringify({ server: 'http://127.0.0.1:47811', key: 'clave-inventada' }));
    sent.push(call);
    if (url.endsWith('/external/next')) return new Response(JSON.stringify({ entry: queue.shift() ?? null }));
    return new Response(null, { status: 204 });
  };
  const importScripts = vi.fn();
  new Function('chrome', 'fetch', 'importScripts', 'logWork', backgroundJs)(chrome, fetch, importScripts, () => {});
  await vi.waitFor(() => expect(sent.filter((s) => s.url.endsWith('/next')).length).toBeGreaterThan(queue.length === 0 ? 0 : 1), {
    timeout: 2000,
  });
  return { fake, sent, chrome, importScripts };
}

describe('RT-31, RT-32 service worker', () => {
  it('RT-31: al arrancar pregunta con su clave, programa la alarma de 30 s y carga el script de la página', async () => {
    const { sent, chrome, importScripts } = await startWorker([]);
    expect(importScripts).toHaveBeenCalledWith('page.js');
    expect(chrome.alarms.create).toHaveBeenCalledWith('poll', { periodInMinutes: 0.5 });
    expect(sent[0]).toMatchObject({ url: 'http://127.0.0.1:47811/api/apps/worklog/external/next', method: 'GET', headers: { 'X-CajonSastre-Key': 'clave-inventada' } });
  });

  it('RT-32: abre el ticket en segundo plano, ejecuta el script, devuelve el resultado, cierra la pestaña y pregunta otra vez', async () => {
    const { fake, sent } = await startWorker([ENTRY]);
    await vi.waitFor(() => expect(sent.some((s) => s.url.endsWith('/result'))).toBe(true));
    expect(fake.created).toEqual([{ url: ENTRY.url, active: false }]);
    expect(fake.injected).toEqual([[ENTRY]]);
    const result = sent.find((s) => s.url.endsWith('/result'))!;
    expect(result).toMatchObject({
      url: 'http://127.0.0.1:47811/api/apps/worklog/external/entries/3/result',
      method: 'POST',
      headers: { 'X-CajonSastre-Key': 'clave-inventada', 'Content-Type': 'application/json' },
      body: { ok: true },
    });
    await vi.waitFor(() => expect(fake.removed).toEqual([41]));
    expect(sent.at(-1)!.url).toMatch(/\/external\/next$/);
  });

  it('RT-32: sin sesión de Jira (la pestaña acabó en otro host) falla con su mensaje y no ejecuta nada', async () => {
    const { fake, sent } = await startWorker([ENTRY], { tabUrl: undefined });
    await vi.waitFor(() => expect(sent.some((s) => s.url.endsWith('/result'))).toBe(true));
    expect(sent.find((s) => s.url.endsWith('/result'))!.body).toEqual({ ok: false, message: 'Inicia sesión en Jira en tu Chrome y vuelve a intentarlo' });
    expect(fake.injected).toEqual([]);
    await vi.waitFor(() => expect(fake.removed).toEqual([41]));
  });

  it('RT-32: una URL que no es de un ticket de Jira Cloud no abre ninguna pestaña', async () => {
    const { fake, sent } = await startWorker([{ ...ENTRY, url: 'https://evil.example/browse/PA-7' }]);
    await vi.waitFor(() => expect(sent.some((s) => s.url.endsWith('/result'))).toBe(true));
    expect(sent.find((s) => s.url.endsWith('/result'))!.body).toEqual({ ok: false, message: 'La dirección del ticket no es de Jira Cloud' });
    expect(fake.created).toEqual([]);
  });

  it('RT-33: el error del script de la página llega tal cual', async () => {
    const { sent } = await startWorker([ENTRY], { result: { ok: false, message: 'No se encontró «Save» en la página de Jira' } });
    await vi.waitFor(() => expect(sent.some((s) => s.url.endsWith('/result'))).toBe(true));
    expect(sent.find((s) => s.url.endsWith('/result'))!.body).toEqual({ ok: false, message: 'No se encontró «Save» en la página de Jira' });
  });
});
