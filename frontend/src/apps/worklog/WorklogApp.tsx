import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, useMiniApp } from '../../platform';
import styles from './worklog.module.css';
import {
  STATUS_LABELS,
  downloadBase64,
  errorMessage,
  shownDate,
  shownMoment,
  ticketOfPath,
  todayIso,
  waiting,
  type ConfigView,
  type Entry,
  type ExtensionStatus,
} from './types';

/** RT-40 */
const SECTIONS = [
  { path: '', label: 'Registrar' },
  { path: '/extension', label: 'Extensión' },
  { path: '/connection', label: 'Conexión' },
];

/** RT-42 */
const POLL_MS = 3000;

function sectionOf(path: string) {
  return SECTIONS.find((s) => s.path === path) ?? SECTIONS[0];
}

/**
 * «Registrar trabajo» (RT-40 a RT-45): pide el ticket, el tiempo, la fecha y un comentario, y deja el registro para la
 * extensión de Chrome, que lo registra en Jira Cloud con la sesión del usuario (ADR-0037).
 */
export function WorklogApp() {
  const { api, path, navigate, setSubtitle } = useMiniApp();
  const section = sectionOf(path);
  const [config, setConfig] = useState<ConfigView | null>(null);
  const [error, setError] = useState<string | null>(null);
  /** RT-43: la clave que llega en /new?ticket=…, para el formulario. */
  const [entryTicket, setEntryTicket] = useState<{ ticket: string } | null>(null);

  useEffect(() => {
    setSubtitle(section.label);
    return () => setSubtitle(null);
  }, [section.label, setSubtitle]);

  // RT-40: sin sitio, abre en «Conexión».
  useEffect(() => {
    api
      .get<ConfigView>('/config')
      .then((received) => {
        setConfig(received);
        if (received.missing.length > 0 && ticketOfPath(path) === null) navigate('/connection', { replace: true });
      })
      .catch((e: unknown) => setError(errorMessage(e)));
    // Solo al abrir: navigate y path no son dependencias.
  }, [api]);

  // RT-43: la subruta de entrada rellena el ticket y pasa a «Registrar» sin quedarse en el historial.
  useEffect(() => {
    const ticket = ticketOfPath(path);
    if (ticket === null) return;
    setEntryTicket({ ticket });
    navigate('', { replace: true });
  }, [path, navigate]);

  return (
    <div className={styles.app}>
      <nav className={styles.tabs} aria-label="Secciones">
        {SECTIONS.map((s) => (
          <button key={s.path} type="button" aria-current={s === section ? 'page' : undefined} onClick={() => navigate(s.path)}>
            {s.label}
          </button>
        ))}
      </nav>
      <div className={styles.body}>
        {error && (
          <p className={styles.error} role="alert">
            {error}
          </p>
        )}
        {!config && !error && <p className={styles.muted}>Cargando…</p>}
        {config && section.path === '' && <Register config={config} entryTicket={entryTicket} />}
        {config && section.path === '/extension' && <ExtensionSection />}
        {config && section.path === '/connection' && <Connection config={config} onSaved={setConfig} />}
      </div>
    </div>
  );
}

// --- Registrar (RT-41 a RT-43) ---

type Field = 'ticket' | 'timeSpent' | 'date' | 'comment';

function Register({ config, entryTicket }: { config: ConfigView; entryTicket: { ticket: string } | null }) {
  const { api, active, navigate, notify } = useMiniApp();
  const today = todayIso();
  const [ticket, setTicket] = useState('');
  const [timeSpent, setTimeSpent] = useState('');
  const [date, setDate] = useState(today);
  const [comment, setComment] = useState('');
  const [busy, setBusy] = useState(false);
  const [fieldError, setFieldError] = useState<{ field: Field | null; text: string } | null>(null);
  const [entries, setEntries] = useState<Entry[] | null>(null);
  const [listError, setListError] = useState<string | null>(null);
  const [status, setStatus] = useState<ExtensionStatus | null>(null);
  const [confirmRetry, setConfirmRetry] = useState<Entry | null>(null);
  const timeRef = useRef<HTMLInputElement>(null);

  // RT-43
  useEffect(() => {
    if (!entryTicket) return;
    setTicket(entryTicket.ticket);
    timeRef.current?.focus();
  }, [entryTicket]);

  const load = useCallback(
    () =>
      Promise.all([api.get<{ entries: Entry[] }>('/entries'), api.get<ExtensionStatus>('/extension/status')])
        .then(([list, extension]) => {
          setEntries(list.entries);
          setStatus(extension);
          setListError(null);
        })
        .catch((e: unknown) => setListError(errorMessage(e))),
    [api],
  );

  useEffect(() => {
    if (active) void load();
  }, [active, load]);

  // RT-42: cada 3 s mientras alguno espera a la extensión y la mini app se ve.
  const pending = entries !== null && waiting(entries);
  useEffect(() => {
    if (!active || !pending) return;
    const timer = setInterval(() => void load(), POLL_MS);
    return () => clearInterval(timer);
  }, [active, pending, load]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setFieldError(null);
    try {
      await api.post<Entry>('/entries', { ticket, timeSpent, date, comment: comment.trim() === '' ? null : comment });
      notify('Enviado a la extensión.');
      setTicket('');
      setTimeSpent('');
      setComment('');
      await load();
    } catch (err) {
      const details = err instanceof ApiError ? (err.details as { field?: Field } | null) : null;
      setFieldError({ field: details?.field ?? null, text: errorMessage(err) });
    } finally {
      setBusy(false);
    }
  };

  const act = async (run: () => Promise<unknown>) => {
    try {
      await run();
    } catch (err) {
      notify(errorMessage(err), 'error');
    }
    await load();
  };

  const errorFor = (field: Field) =>
    fieldError?.field === field ? (
      <span className={styles.error} id={`worklog-${field}-error`}>
        {fieldError.text}
      </span>
    ) : null;
  const invalid = (field: Field) => (fieldError?.field === field ? { 'aria-invalid': true, 'aria-describedby': `worklog-${field}-error` } : {});

  return (
    <>
      {config.missing.length > 0 && (
        <p className={styles.notice}>
          Falta el sitio de Jira.{' '}
          <button type="button" className={styles.link} onClick={() => navigate('/connection')}>
            Ir a Conexión
          </button>
        </p>
      )}
      {status && !status.connected && (
        <p className={styles.notice} role="status">
          La extensión no está conectada: el trabajo se registrará cuando se conecte.{' '}
          <button type="button" className={styles.link} onClick={() => navigate('/extension')}>
            Extensión
          </button>
        </p>
      )}

      <form className={styles.panel} onSubmit={submit} aria-label="Registrar trabajo">
        <div className={styles.grid}>
          <label className={styles.field}>
            Ticket
            <input value={ticket} onChange={(e) => setTicket(e.target.value)} placeholder="ABC-123" {...invalid('ticket')} />
            {errorFor('ticket')}
          </label>
          <label className={styles.field}>
            Tiempo
            <input ref={timeRef} value={timeSpent} onChange={(e) => setTimeSpent(e.target.value)} placeholder="1h 30m" {...invalid('timeSpent')} />
            {errorFor('timeSpent')}
          </label>
          <label className={styles.field}>
            Fecha
            <input type="date" value={date} max={today} onChange={(e) => setDate(e.target.value)} {...invalid('date')} />
            {errorFor('date')}
          </label>
        </div>
        <label className={styles.field}>
          Comentario (opcional)
          <textarea value={comment} rows={3} onChange={(e) => setComment(e.target.value)} {...invalid('comment')} />
          {errorFor('comment')}
        </label>
        {fieldError && fieldError.field === null && (
          <p className={styles.error} role="alert">
            {fieldError.text}
          </p>
        )}
        <div className={styles.actions}>
          <button type="submit" className={styles.primary} disabled={busy}>
            Registrar
          </button>
        </div>
      </form>

      {listError && (
        <p className={styles.error} role="alert">
          {listError}
        </p>
      )}
      {entries && entries.length === 0 && <p className={styles.muted}>Todavía no has registrado trabajo.</p>}
      {entries && entries.length > 0 && (
        <table className={styles.table} aria-label="Registros">
          <thead>
            <tr>
              <th>Ticket</th>
              <th>Tiempo</th>
              <th>Fecha</th>
              <th>Comentario</th>
              <th>Estado</th>
              <th>
                <span className={styles.hidden}>Acciones</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {entries.map((e) => (
              <tr key={e.id}>
                <td>
                  {config.siteUrl ? <a href={`${config.siteUrl}/browse/${e.ticket}`}>{e.ticket}</a> : e.ticket}
                </td>
                <td>{e.timeSpent}</td>
                <td>{shownDate(e.date)}</td>
                <td className={styles.comment}>{e.comment}</td>
                <td>
                  <span className={styles.status} data-status={e.status}>
                    {STATUS_LABELS[e.status]}
                  </span>
                  {e.message && <div className={styles.message}>{e.message}</div>}
                </td>
                <td className={styles.rowActions}>
                  {e.status === 'pending' && (
                    <button type="button" onClick={() => void act(() => api.delete(`/entries/${e.id}`))}>
                      Cancelar
                    </button>
                  )}
                  {(e.status === 'failed' || e.status === 'unknown') && (
                    <button
                      type="button"
                      onClick={() =>
                        e.status === 'unknown' ? setConfirmRetry(e) : void act(() => api.post(`/entries/${e.id}/retry`, {}))
                      }
                    >
                      Volver a intentar
                    </button>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      {confirmRetry && (
        <Confirm
          title="Volver a intentar"
          action="Volver a intentar"
          onAnswer={(yes) => {
            const target = confirmRetry;
            setConfirmRetry(null);
            if (yes) void act(() => api.post(`/entries/${target.id}/retry`, {}));
          }}
        >
          <p>
            No se sabe si el trabajo de {confirmRetry.ticket} se registró. Puede que ya esté en Jira: compruébalo antes para
            no registrarlo dos veces.
          </p>
        </Confirm>
      )}
    </>
  );
}

// --- Extensión (RT-44) ---

function ExtensionSection() {
  const { api, active, notify } = useMiniApp();
  const [status, setStatus] = useState<ExtensionStatus | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirmKey, setConfirmKey] = useState(false);

  const load = useCallback(
    () =>
      api
        .get<ExtensionStatus>('/extension/status')
        .then(setStatus)
        .catch(() => {}),
    [api],
  );
  useEffect(() => {
    if (active) void load();
  }, [active, load]);

  const download = async () => {
    setBusy(true);
    try {
      const pkg = await api.get<{ filename: string; content: string }>('/extension/package');
      downloadBase64(pkg.filename, pkg.content);
    } catch (e) {
      notify(errorMessage(e), 'error');
    } finally {
      setBusy(false);
    }
  };

  const newKey = async () => {
    try {
      await api.post('/extension/key', {});
      notify('Clave nueva generada: descarga la extensión otra vez.');
    } catch (e) {
      notify(errorMessage(e), 'error');
    }
    await load();
  };

  return (
    <div className={styles.panel}>
      <p role="status">
        {status === null
          ? 'Comprobando la extensión…'
          : status.connected
            ? 'La extensión está conectada.'
            : status.lastSeen
              ? `La extensión no está conectada desde el ${shownMoment(status.lastSeen)}.`
              : 'La extensión nunca se ha conectado.'}
      </p>
      <div className={styles.actions}>
        <button type="button" className={styles.primary} disabled={busy} onClick={() => void download()}>
          Descargar extensión
        </button>
      </div>
      <h3>Instalarla en Chrome</h3>
      <ol className={styles.steps}>
        <li>Descomprime el zip en una carpeta que no vayas a borrar.</li>
        <li>
          Abre <span className={styles.mono}>chrome://extensions</span> en tu Chrome.
        </li>
        <li>Activa «Modo de desarrollador», arriba a la derecha.</li>
        <li>Pulsa «Cargar descomprimida» y elige la carpeta cajonsastre-registrar-trabajo.</li>
      </ol>
      <p className={styles.muted}>
        Para una versión nueva, descomprime el zip en la misma carpeta y pulsa «Actualizar» en{' '}
        <span className={styles.mono}>chrome://extensions</span>. Ten abierta la sesión de Jira en ese Chrome.
      </p>
      <p className={styles.notice}>
        El zip lleva la clave con la que la extensión se identifica ante Cajón de sastre: no lo compartas.
      </p>
      <div className={styles.actions}>
        <button type="button" onClick={() => setConfirmKey(true)}>
          Generar otra clave
        </button>
      </div>
      {confirmKey && (
        <Confirm
          title="Generar otra clave"
          action="Generar otra clave"
          onAnswer={(yes) => {
            setConfirmKey(false);
            if (yes) void newKey();
          }}
        >
          <p>La extensión instalada dejará de recibir registros hasta que descargues la nueva y la recargues en Chrome.</p>
        </Confirm>
      )}
    </div>
  );
}

// --- Conexión (RT-45) ---

function Connection({ config, onSaved }: { config: ConfigView; onSaved: (c: ConfigView) => void }) {
  const { api, notify } = useMiniApp();
  const [site, setSite] = useState(config.siteUrl ?? '');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const save = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const saved = await api.put<ConfigView>('/config', { siteUrl: site.trim() === '' ? null : site.trim() });
      setSite(saved.siteUrl ?? '');
      onSaved(saved);
      notify('Sitio guardado.');
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className={styles.panel} onSubmit={save} aria-label="Conexión">
      {config.missing.length > 0 && <p className={styles.notice}>Falta el sitio de Jira Cloud.</p>}
      <label className={styles.field}>
        Sitio
        <input
          value={site}
          onChange={(e) => setSite(e.target.value)}
          placeholder="https://<empresa>.atlassian.net"
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? 'worklog-site-error' : undefined}
        />
        {error && (
          <span className={styles.error} id="worklog-site-error">
            {error}
          </span>
        )}
      </label>
      <p className={styles.muted}>
        Es el mismo sitio que en «Tableros Jira». Esta mini app no usa el token: registra el trabajo con la sesión de Jira de
        tu Chrome habitual, a través de su extensión.
      </p>
      <div className={styles.actions}>
        <button type="submit" className={styles.primary} disabled={busy}>
          Guardar
        </button>
      </div>
    </form>
  );
}

// --- Confirmación (U-05) ---

function Confirm({
  title,
  action,
  onAnswer,
  children,
}: {
  title: string;
  action: string;
  onAnswer: (yes: boolean) => void;
  children: React.ReactNode;
}) {
  const dialog = useRef<HTMLDivElement>(null);
  useEffect(() => {
    dialog.current?.querySelector<HTMLElement>('button[data-primary]')?.focus();
  }, []);
  return (
    <div className={styles.overlay}>
      <div
        ref={dialog}
        className={styles.dialog}
        role="alertdialog"
        aria-modal="true"
        aria-label={title}
        onKeyDown={(e) => {
          if (e.key === 'Escape') {
            e.preventDefault();
            e.stopPropagation();
            onAnswer(false);
          }
        }}
      >
        <h2>{title}</h2>
        <div className={styles.dialogBody}>{children}</div>
        <div className={styles.actions}>
          <button type="button" onClick={() => onAnswer(false)}>
            Cancelar
          </button>
          <button type="button" data-primary className={styles.danger} onClick={() => onAnswer(true)}>
            {action}
          </button>
        </div>
      </div>
    </div>
  );
}
