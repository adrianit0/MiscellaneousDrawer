/*
 * RT-31, RT-32: el service worker de la extensión. Pregunta a Cajón de sastre por el siguiente registro, lo registra en
 * una pestaña en primer plano, con su ventana al frente (ADR-0039), con el script de la página (page.js) y devuelve el resultado. Nunca hace dos a la vez.
 */
importScripts('page.js');

const KEY_HEADER = 'X-CajonSastre-Key';
const ALARM = 'poll';
const LOAD_MS = 60000;
const TOTAL_MS = 90000;
const LOGIN = 'Inicia sesión en Jira en tu Chrome y vuelve a intentarlo';
const TIMEOUT = 'Jira no respondió a tiempo';
const TICKET_URL = /^https:\/\/[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.atlassian\.net\/browse\/[A-Z][A-Z0-9_]{1,19}-[1-9][0-9]{0,9}$/i;

let busy = false;

async function readConfig() {
  const response = await fetch(chrome.runtime.getURL('config.json'));
  return response.json();
}

/** RT-31: al arrancar, con cada alarma y justo después de terminar un registro. */
async function poll() {
  if (busy) return;
  busy = true;
  try {
    const config = await readConfig();
    for (;;) {
      const response = await fetch(config.server + '/api/apps/worklog/external/next', {
        headers: { [KEY_HEADER]: config.key },
      });
      if (response.status !== 200) return;
      const { entry } = await response.json();
      if (!entry) return;
      const result = await register(entry);
      await fetch(config.server + '/api/apps/worklog/external/entries/' + entry.id + '/result', {
        method: 'POST',
        headers: { [KEY_HEADER]: config.key, 'Content-Type': 'application/json' },
        body: JSON.stringify(result),
      });
    }
  } catch (e) {
    // RT-31: un fallo de red se ignora hasta la siguiente vez.
  } finally {
    busy = false;
  }
}

/** RT-32: el registro entero, con su tope de tiempo y la pestaña cerrada siempre. */
async function register(entry) {
  if (typeof entry.url !== 'string' || !TICKET_URL.test(entry.url)) {
    return { ok: false, message: 'La dirección del ticket no es de Jira Cloud' };
  }
  let tabId = null;
  let timer = null;
  const timeout = new Promise((resolve) => {
    timer = setTimeout(() => resolve({ ok: false, message: TIMEOUT }), TOTAL_MS);
  });
  const work = (async () => {
    // ADR-0039: en primer plano y con su ventana al frente, para que el usuario vea lo que se hace.
    const tab = await chrome.tabs.create({ url: entry.url, active: true });
    tabId = tab.id;
    if (tab.windowId !== undefined) await chrome.windows.update(tab.windowId, { focused: true }).catch(() => {});
    if (!(await loaded(tabId))) return { ok: false, message: TIMEOUT };
    const current = await chrome.tabs.get(tabId);
    // Sin permiso para el host al que fue (el inicio de sesión), Chrome no da su URL.
    if (!current.url || new URL(current.url).host !== new URL(entry.url).host) {
      return { ok: false, message: LOGIN };
    }
    const [injection] = await chrome.scripting.executeScript({
      target: { tabId },
      func: logWork,
      args: [entry],
    });
    const result = injection && injection.result;
    if (!result || typeof result.ok !== 'boolean') {
      return { ok: false, message: 'El script de la página de Jira no devolvió un resultado' };
    }
    return result.ok ? { ok: true } : { ok: false, message: String(result.message || 'Error en Jira').slice(0, 300) };
  })().catch((e) => ({ ok: false, message: ('Error en Chrome: ' + (e && e.message ? e.message : e)).slice(0, 300) }));
  try {
    return await Promise.race([work, timeout]);
  } finally {
    clearTimeout(timer);
    if (tabId !== null) chrome.tabs.remove(tabId).catch(() => {});
  }
}

/** Espera a que la pestaña termine de cargar, como mucho LOAD_MS. */
function loaded(tabId) {
  return new Promise((resolve) => {
    const done = (value) => {
      clearTimeout(timer);
      chrome.tabs.onUpdated.removeListener(listener);
      resolve(value);
    };
    const listener = (id, info) => {
      if (id === tabId && info.status === 'complete') done(true);
    };
    const timer = setTimeout(() => done(false), LOAD_MS);
    chrome.tabs.onUpdated.addListener(listener);
    chrome.tabs.get(tabId).then((tab) => {
      if (tab.status === 'complete') done(true);
    }, () => done(false));
  });
}

chrome.alarms.create(ALARM, { periodInMinutes: 0.5 });
chrome.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === ALARM) poll();
});
chrome.runtime.onStartup.addListener(poll);
chrome.runtime.onInstalled.addListener(poll);
poll();
