/*
 * RT-33: registra el trabajo en la página de un ticket de Jira Cloud pulsando «⋯» → «Log work», rellenando el diálogo y
 * pulsando «Save», con pausas para que Jira valide y otra pulsación si el diálogo sigue abierto con un error (ADR-0039). El service worker la ejecuta en la pestaña con chrome.scripting, que la serializa:
 * todo lo que usa tiene que estar dentro de la función.
 *
 * Devuelve {ok: true} si el diálogo se cierra sin error, o {ok: false, message} con el error de Jira o el elemento que
 * no apareció.
 */
// eslint-disable-next-line no-unused-vars
async function logWork(entry, overrides) {
  /*
   * Los elementos de la página, tomados de la página real del sitio (RT-33). Cada uno se busca por sus selectores, en
   * orden, y si no, por sus textos: el aria-label, la etiqueta de un campo o el texto de un botón o de un elemento de
   * menú, sin distinguir mayúsculas.
   */
  const TABLE = {
    more: {
      name: '«⋯» (más acciones)',
      selectors: ['[data-testid="issue-meatball-menu.ui.dropdown-trigger.button"]'],
      labels: ['More actions', 'More', 'Más acciones', 'Acciones'],
    },
    logWork: {
      name: '«Log work»',
      selectors: [],
      texts: ['Log work', 'Registrar trabajo', 'Registrar horas'],
    },
    dialog: {
      name: 'el diálogo «Log work»',
      selectors: ['[role="dialog"]', 'section[aria-modal="true"]'],
    },
    timeSpent: {
      name: '«Time spent»',
      selectors: [],
      labels: ['Time spent', 'Tiempo invertido', 'Tiempo empleado'],
    },
    date: {
      name: '«Date»',
      selectors: [],
      labels: ['Date', 'Date started', 'Fecha', 'Fecha de inicio'],
    },
    comment: {
      name: '«Comment»',
      selectors: [],
      labels: ['Comment', 'Work description', 'Comentario', 'Descripción del trabajo'],
    },
    adjust: {
      name: '«Adjust remaining automatically»',
      selectors: [],
      labels: ['Adjust remaining automatically', 'Adjust automatically', 'Ajustar automáticamente'],
    },
    save: {
      name: '«Save»',
      selectors: [],
      texts: ['Save', 'Guardar'],
    },
    error: {
      selectors: ['[role="alert"]', '[id$="-error"]', '[data-testid*="error"]'],
    },
    // El formato del día en «Date»: dd, d, MM, M, MMM (ene…), yyyy y yy.
    dateFormat: 'dd/MM/yyyy',
    months: ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'],
    // Tiempo máximo de espera de cada elemento y del cierre del diálogo.
    waitMs: 20000,
    stepMs: 100,
    // ADR-0039: pausas para que Jira valide antes de guardar, y reintentos de «Save» con el diálogo abierto.
    fieldPauseMs: 300,
    beforeSaveMs: 1000,
    errorSettleMs: 1000,
    retryMs: 1500,
    saveAttempts: 3,
  };
  const table = Object.assign({}, TABLE, overrides || {});

  class Missing extends Error {}

  const norm = (s) => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const visible = (el) => !!el && el.isConnected && !el.closest('[hidden], [aria-hidden="true"]');

  function bySelectors(root, spec) {
    for (const s of spec.selectors || []) {
      const el = Array.from(root.querySelectorAll(s)).find(visible);
      if (el) return el;
    }
    return null;
  }

  function byLabel(root, spec) {
    const wanted = (spec.labels || []).map(norm);
    if (wanted.length === 0) return null;
    for (const el of root.querySelectorAll('[aria-label]')) {
      if (visible(el) && wanted.includes(norm(el.getAttribute('aria-label')))) return el;
    }
    for (const label of root.querySelectorAll('label')) {
      if (!visible(label) || !wanted.includes(norm(label.textContent))) continue;
      const id = label.getAttribute('for');
      const target = id ? (root.ownerDocument || root).getElementById(id) : null;
      if (target) return target;
      const inner = label.querySelector('input, textarea, [contenteditable="true"]');
      if (inner) return inner;
    }
    return null;
  }

  function byText(root, spec) {
    const wanted = (spec.texts || []).map(norm);
    if (wanted.length === 0) return null;
    const candidates = root.querySelectorAll('button, [role="menuitem"], [role="button"], a, span');
    for (const el of candidates) {
      if (visible(el) && wanted.includes(norm(el.textContent))) {
        return el.closest('button, [role="menuitem"], [role="button"], a') || el;
      }
    }
    return null;
  }

  function find(root, spec) {
    return bySelectors(root, spec) || byLabel(root, spec) || byText(root, spec);
  }

  async function wait(root, spec) {
    const until = Date.now() + table.waitMs;
    for (;;) {
      const el = find(root, spec);
      if (el) return el;
      if (Date.now() >= until) throw new Missing('No se encontró ' + spec.name + ' en la página de Jira');
      await sleep(table.stepMs);
    }
  }

  function setValue(el, value) {
    el.focus();
    if (el.isContentEditable) {
      const doc = el.ownerDocument;
      if (typeof doc.execCommand === 'function') {
        doc.execCommand('selectAll', false);
        doc.execCommand('insertText', false, value);
      }
      if (norm(el.textContent) !== norm(value)) {
        el.textContent = value;
        el.dispatchEvent(new InputEvent('input', { bubbles: true, data: value, inputType: 'insertText' }));
      }
      return;
    }
    const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, value);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
  }

  function formatDate(iso) {
    const [y, m, d] = iso.split('-').map(Number);
    const two = (n) => String(n).padStart(2, '0');
    return table.dateFormat.replace(/yyyy|yy|MMM|MM|M|dd|d/g, (t) => ({
      yyyy: String(y),
      yy: two(y % 100),
      MMM: table.months[m - 1],
      MM: two(m),
      M: String(m),
      dd: two(d),
      d: String(d),
    })[t]);
  }

  function errorText(dialog) {
    const el = bySelectors(dialog, table.error);
    const text = el ? el.textContent.replace(/\s+/g, ' ').trim() : '';
    return text ? text.slice(0, 300) : null;
  }

  /** ADR-0039: sale del campo, como al pulsar Tab, y deja a Jira un momento para validarlo. */
  async function leave(el) {
    el.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    el.dispatchEvent(new FocusEvent('blur'));
    if (typeof el.blur === 'function') el.blur();
    await sleep(table.fieldPauseMs);
  }

  /**
   * ADR-0039: tras pulsar «Save», el diálogo se cierra (guardado) o, pasado errorSettleMs, sigue abierto con un error.
   * Un error que se ve antes de ese momento puede ser el de antes de pulsar, así que se espera a que se asiente.
   */
  async function afterSave(dialog) {
    const clicked = Date.now();
    const until = clicked + table.waitMs;
    for (;;) {
      await sleep(table.stepMs);
      if (!visible(dialog)) return { closed: true };
      const error = errorText(dialog);
      if (error && Date.now() - clicked >= table.errorSettleMs) return { closed: false, error };
      if (Date.now() >= until) return { closed: false, error: null };
    }
  }

  try {
    const doc = document;
    (await wait(doc, table.more)).click();
    (await wait(doc, table.logWork)).click();
    const dialog = await wait(doc, table.dialog);

    const time = await wait(dialog, table.timeSpent);
    setValue(time, entry.timeSpent);
    await leave(time);
    const date = await wait(dialog, table.date);
    setValue(date, formatDate(entry.date));
    date.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await leave(date);
    if (entry.comment) {
      const comment = await wait(dialog, table.comment);
      setValue(comment, entry.comment);
      await leave(comment);
    }
    const adjust = await wait(dialog, table.adjust);
    if (!adjust.checked && adjust.getAttribute('aria-checked') !== 'true') adjust.click();

    // ADR-0039: Jira valida los campos un momento después de escribirlos; guardar antes falla.
    await sleep(table.beforeSaveMs);
    let lastError = null;
    for (let attempt = 1; attempt <= table.saveAttempts; attempt++) {
      if (!visible(dialog)) return { ok: true };
      (await wait(dialog, table.save)).click();
      const outcome = await afterSave(dialog);
      if (outcome.closed) return { ok: true };
      if (!outcome.error) return { ok: false, message: 'Jira no cerró el diálogo después de guardar' };
      // Con el diálogo abierto y un error, Jira no ha guardado: volver a pulsar no duplica nada.
      lastError = outcome.error;
      if (attempt < table.saveAttempts) await sleep(table.retryMs);
    }
    return { ok: false, message: lastError };
  } catch (e) {
    const message = e instanceof Missing ? e.message : 'Error en la página de Jira: ' + (e && e.message ? e.message : e);
    return { ok: false, message: message.slice(0, 300) };
  }
}
