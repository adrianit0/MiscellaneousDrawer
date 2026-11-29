import { useCallback, useEffect, useState } from 'react';
import { ApiError, useAppState, useMiniApp } from '../../platform';
import { Confirm, EntriesTable } from './parts';
import styles from './worklog.module.css';
import { POLL_MS, counts, errorMessage, waiting, type Batch, type ConfigView, type Entry, type LineError } from './types';

/** RT-17: el texto puede tener 20 000 caracteres como mucho. */
const MAX_TEXT = 20000;

const EXAMPLE = `# Semana 45
AT-1 1h 03/nov/26 Comentario de pruebas
AT-2 2h 30m 04/nov/26`;

/**
 * RT-46, RT-47: el registro masivo. Un texto con una línea por registro crea un lote, que la extensión registra de uno en
 * uno; el último lote se ve debajo con su progreso y se puede parar (ADR-0040).
 */
export function BatchSection({ config }: { config: ConfigView }) {
  const { api, active, notify } = useMiniApp();
  const [text, setText] = useAppState<string>('batchText', '');
  const [lastBatch, setLastBatch] = useAppState<number | null>('lastBatch', null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [lineErrors, setLineErrors] = useState<LineError[]>([]);
  const [entries, setEntries] = useState<Entry[] | null>(null);
  const [confirmStop, setConfirmStop] = useState(false);

  const load = useCallback(() => {
    if (lastBatch === null) return Promise.resolve();
    return api
      .get<{ entries: Entry[] }>('/entries')
      .then((r) => setEntries(r.entries.filter((e) => e.batchId === lastBatch).sort((a, b) => a.id - b.id)))
      .catch(() => {});
  }, [api, lastBatch]);

  useEffect(() => {
    if (active) void load();
  }, [active, load]);

  // RT-47: como la lista de RT-42, cada 3 s mientras alguno espera y la mini app se ve.
  const pending = entries !== null && waiting(entries);
  useEffect(() => {
    if (!active || !pending) return;
    const timer = setInterval(() => void load(), POLL_MS);
    return () => clearInterval(timer);
  }, [active, pending, load]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setLineErrors([]);
    try {
      const created = await api.post<Batch>('/batches', { text });
      notify(`Lote ${created.batchId} en cola: ${created.entries.length} registros`);
      setText('');
      setEntries(created.entries);
      setLastBatch(created.batchId);
    } catch (err) {
      const details = err instanceof ApiError ? (err.details as { lines?: LineError[] } | null) : null;
      setError(errorMessage(err));
      setLineErrors(details?.lines ?? []);
    } finally {
      setBusy(false);
    }
  };

  const queued = entries?.filter((e) => e.status === 'pending').length ?? 0;

  const stop = async () => {
    if (lastBatch === null) return;
    try {
      const r = await api.post<{ cancelled: number }>(`/batches/${lastBatch}/stop`, {});
      notify(`Lote ${lastBatch} parado: ${r.cancelled} cancelados`);
    } catch (err) {
      notify(errorMessage(err), 'error');
    }
    await load();
  };

  return (
    <>
      {config.missing.length > 0 && <p className={styles.notice}>Falta el sitio de Jira: configúralo en «Conexión».</p>}
      <form className={styles.panel} onSubmit={submit} aria-label="Registro masivo">
        <label className={styles.field}>
          Registros, uno por línea
          <textarea
            className={styles.batchText}
            value={text}
            rows={10}
            maxLength={MAX_TEXT}
            spellCheck={false}
            placeholder={EXAMPLE}
            onChange={(e) => setText(e.target.value)}
            aria-invalid={error ? true : undefined}
            aria-describedby="worklog-batch-help"
          />
        </label>
        <p className={styles.muted} id="worklog-batch-help">
          Cada línea es <span className={styles.mono}>&lt;ticket&gt; &lt;tiempo&gt; &lt;fecha&gt; &lt;comentario&gt;</span>, con la
          fecha como <span className={styles.mono}>03/nov/26</span> y el comentario opcional. Las líneas en blanco y las que
          empiezan por <span className={styles.mono}>#</span> no cuentan. Se registran de una en una, en este orden.
        </p>
        {error && (
          <div className={styles.error} role="alert">
            <p>{error}</p>
            {lineErrors.length > 0 && (
              <ul className={styles.lineErrors}>
                {lineErrors.map((l) => (
                  <li key={l.line}>
                    Línea {l.line}: {l.message}
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}
        <div className={styles.actions}>
          <button type="submit" className={styles.primary} disabled={busy || text.trim() === ''}>
            Registrar lote
          </button>
        </div>
      </form>

      {lastBatch !== null && entries !== null && (
        <section className={styles.panel} aria-label={`Lote ${lastBatch}`}>
          <div className={styles.actions}>
            <h3>Lote {lastBatch}</h3>
            <span className={styles.muted} role="status">
              {counts(entries)
                .map((c) => `${c.label}: ${c.count}`)
                .join(' · ')}
            </span>
            <span className={styles.spacer} />
            {queued > 0 && (
              <button type="button" onClick={() => void load().then(() => setConfirmStop(true))}>
                Parar lote
              </button>
            )}
          </div>
          <EntriesTable entries={entries} siteUrl={config.siteUrl} label={`Registros del lote ${lastBatch}`} />
        </section>
      )}

      {confirmStop && queued > 0 && (
        <Confirm
          title="Parar lote"
          action="Parar lote"
          onAnswer={(yes) => {
            setConfirmStop(false);
            if (yes) void stop();
          }}
        >
          <p>
            {queued === 1 ? 'El registro que sigue en cola pasará' : `Los ${queued} registros que siguen en cola pasarán`} a
            «Cancelado». El que se está registrando termina.
          </p>
        </Confirm>
      )}
    </>
  );
}
