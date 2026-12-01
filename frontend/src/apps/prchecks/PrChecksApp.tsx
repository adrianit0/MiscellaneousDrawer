import { useCallback, useEffect, useRef, useState } from 'react';
import { useMiniApp } from '../../platform';
import { Connection } from './Connection';
import { PullTable } from './PullTable';
import styles from './prchecks.module.css';
import { errorMessage, formatTime, isReady, type Check, type ConfigView, type Pull, type PullList, type Status } from './types';

/** SP-45: cada cuánto se vuelve a pedir la lista mientras está a la vista. */
export const POLL_MS = 60_000;

/** SP-40 */
const SECTIONS = [
  { path: '', label: 'Abiertos' },
  { path: '/closed', label: 'Cerrados' },
  { path: '/connection', label: 'Conexión' },
];

/** «Seguimiento de PR» (SP-40 a SP-45): tus PR abiertos de Bitbucket Cloud y el estado de sus cinco comprobaciones. */
export function PrChecksApp() {
  const { api, active, path, navigate, notify, setSubtitle } = useMiniApp();
  const section = SECTIONS.find((s) => s.path === path) ?? SECTIONS[0];
  const [config, setConfig] = useState<ConfigView | null>(null);
  const [configError, setConfigError] = useState<string | null>(null);
  const [list, setList] = useState<PullList | null>(null);
  const [listError, setListError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [confirmingClear, setConfirmingClear] = useState(false);
  /** Solo cuenta la respuesta de la última lista pedida: un cambio local invalida las que están en vuelo. */
  const request = useRef(0);
  /** La última actualización lanzada, para saber cuándo termina. */
  const refreshRun = useRef(0);
  /** SP-45: mientras hay una actualización, la consulta periódica no la pisa. */
  const inFlight = useRef(false);

  const configured = config !== null && config.missing.length === 0;

  useEffect(() => {
    setSubtitle(section.label);
    return () => setSubtitle(null);
  }, [section.label, setSubtitle]);

  useEffect(() => {
    api
      .get<ConfigView>('/config')
      .then((received) => {
        setConfig(received);
        setConfigError(null);
        // SP-40: sin conexión completa, abre en «Conexión».
        if (received.missing.length > 0) navigate('/connection', { replace: true });
      })
      .catch((e: unknown) => setConfigError(errorMessage(e)));
    // Solo al abrir: navigate no es una dependencia.
  }, [api]);

  /** SP-30: lo guardado, sin contactar con Bitbucket. */
  const reload = useCallback(async () => {
    const mine = ++request.current;
    try {
      const received = await api.get<PullList>('/pulls');
      if (mine === request.current) setList(received);
      return received;
    } catch (e) {
      if (mine === request.current) setListError(errorMessage(e));
      return null;
    }
  }, [api]);

  /** SP-42: «Actualizar» y al abrirse. Un error de Bitbucket también queda en la lista (SP-13). */
  const refresh = useCallback(async () => {
    const run = ++refreshRun.current;
    const mine = ++request.current;
    inFlight.current = true;
    setRefreshing(true);
    try {
      const received = await api.post<PullList>('/refresh');
      if (mine === request.current) {
        setList(received);
        setListError(null);
      } else {
        // Hubo un cambio local mientras tanto: se pide la lista otra vez.
        await reload();
      }
    } catch (e) {
      const message = errorMessage(e);
      const received = await reload();
      // La lista ya lleva el error de Bitbucket (SP-13): no se repite.
      setListError(received?.error === message ? null : message);
    } finally {
      if (run === refreshRun.current) {
        inFlight.current = false;
        setRefreshing(false);
      }
    }
  }, [api, reload]);

  // SP-42, SP-45: al verse, lo guardado y una actualización; después, la lista cada 60 s.
  useEffect(() => {
    if (!active || !configured) return;
    let stopped = false;
    void reload().then(() => {
      if (!stopped) void refresh();
    });
    const timer = setInterval(() => {
      if (!inFlight.current) void reload();
    }, POLL_MS);
    return () => {
      stopped = true;
      clearInterval(timer);
    };
  }, [active, configured, reload, refresh]);

  /** SP-43: se ve al momento, se guarda y, si falla, vuelve al estado anterior. */
  const mark = async (pull: Pull, check: Check, status: Status) => {
    const replace = (next: Pull) =>
      setList((current) =>
        current
          ? {
              ...current,
              open: current.open.map((p) => (p.id === next.id ? next : p)),
              closed: current.closed.map((p) => (p.id === next.id ? next : p)),
            }
          : current,
      );
    request.current++;
    const checks = { ...pull.checks, [check]: status };
    replace({ ...pull, checks, ready: isReady(checks) });
    try {
      replace(await api.put<Pull>(`/pulls/${pull.id}/checks/${check}`, { status }));
    } catch (e) {
      replace(pull);
      notify(errorMessage(e), 'error');
    }
  };

  /** SP-44 */
  const remove = async (pull: Pull) => {
    try {
      request.current++;
      await api.delete(`/closed/${pull.id}`);
      setList((current) => (current ? { ...current, closed: current.closed.filter((p) => p.id !== pull.id) } : current));
    } catch (e) {
      notify(errorMessage(e), 'error');
    }
  };

  /** SP-44 */
  const clear = async () => {
    setConfirmingClear(false);
    try {
      request.current++;
      await api.delete('/closed');
      setList((current) => (current ? { ...current, closed: [] } : current));
      notify('Historial vaciado.');
    } catch (e) {
      notify(errorMessage(e), 'error');
    }
  };

  const status = list && (
    <span className={styles.muted} role="status" aria-label="Última actualización">
      {refreshing
        ? 'Actualizando…'
        : list.refreshedAt
          ? `Actualizado a las ${formatTime(list.refreshedAt)}`
          : 'Sin actualizar todavía'}
    </span>
  );

  return (
    <div className={styles.app}>
      <nav className={styles.tabs} aria-label="Secciones">
        {SECTIONS.map((s) => (
          <button key={s.path} type="button" aria-current={s === section ? 'page' : undefined} onClick={() => navigate(s.path)}>
            {s.label}
            {s.path === '' && list ? ` (${list.open.length})` : ''}
            {s.path === '/closed' && list ? ` (${list.closed.length})` : ''}
          </button>
        ))}
      </nav>

      {configError && (
        <p className={styles.error} role="alert">
          {configError}
        </p>
      )}
      {!config && !configError && <p className={styles.muted}>Cargando…</p>}

      {config && section.path === '/connection' && (
        <Connection
          config={config}
          onSaved={(next) => {
            setConfig(next);
            setList(null);
          }}
        />
      )}

      {config && section.path !== '/connection' && !configured && (
        <div className={styles.panel}>
          <p>Falta configurar la conexión con Bitbucket.</p>
          <div className={styles.actions}>
            <button type="button" className={styles.primary} onClick={() => navigate('/connection')}>
              Ir a Conexión
            </button>
          </div>
        </div>
      )}

      {configured && section.path === '' && (
        <>
          <div className={styles.toolbar}>
            <button type="button" className={styles.primary} disabled={refreshing} onClick={() => void refresh()}>
              Actualizar
            </button>
            {status}
            <span className={styles.spacer} />
            <span className={styles.muted}>Tus PR abiertos en {config.repositories.join(', ')}</span>
          </div>
          {(listError ?? list?.error) && (
            <p className={styles.error} role="alert">
              {listError ?? list?.error}
            </p>
          )}
          {list && list.open.length === 0 && (
            <p className={styles.muted}>No tienes PR abiertos en los repositorios configurados.</p>
          )}
          {list && list.open.length > 0 && <PullTable label="PR abiertos" pulls={list.open} onMark={(p, c, s) => void mark(p, c, s)} />}
        </>
      )}

      {configured && section.path === '/closed' && (
        <>
          <div className={styles.toolbar}>
            {confirmingClear ? (
              <>
                <span>¿Vaciar el historial? Se borran sus PR y sus marcas.</span>
                <button type="button" className={styles.danger} onClick={() => void clear()}>
                  Sí, vaciar
                </button>
                <button type="button" onClick={() => setConfirmingClear(false)}>
                  No
                </button>
              </>
            ) : (
              <button type="button" disabled={!list || list.closed.length === 0} onClick={() => setConfirmingClear(true)}>
                Vaciar historial
              </button>
            )}
            <span className={styles.spacer} />
            {status}
          </div>
          {list && list.closed.length === 0 && <p className={styles.muted}>No hay PR cerrados.</p>}
          {list && list.closed.length > 0 && (
            <PullTable
              label="PR cerrados"
              pulls={list.closed}
              history
              onMark={(p, c, s) => void mark(p, c, s)}
              onRemove={(p) => void remove(p)}
            />
          )}
        </>
      )}
    </div>
  );
}
