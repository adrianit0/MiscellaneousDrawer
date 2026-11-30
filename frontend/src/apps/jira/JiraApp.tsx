import { useCallback, useEffect, useMemo, useState } from 'react';
import { useMiniApp } from '../../platform';
import { BoardView } from './BoardView';
import { Confirm } from './Confirm';
import { Connection } from './Connection';
import { useDetailCache } from './detailCache';
import { BoardsSection } from './Editor';
import type { SavedFilter } from './filters';
import { FiltersSection } from './FiltersSection';
import { useBoardCache, useIssueCache } from './issueCache';
import { MetricsView } from './MetricsView';
import { useTypeIcons } from './typeIcons';
import styles from './jira.module.css';
import { boardOfPath, errorMessage, ticketKey, ticketOfPath, type Board, type BoardMetrics, type ConfigView } from './types';

/** JR-30 */
const SECTIONS = [
  { path: '', label: 'Tableros' },
  { path: '/metrics', label: 'Métricas' },
  { path: '/boards', label: 'Configurar tableros' },
  { path: '/filters', label: 'Filtros' },
  { path: '/connection', label: 'Conexión' },
];

/**
 * La sección de una subruta: «/boards/3» es «Configurar tableros» y «/filters/2», «Filtros»; «/ticket/PA-7» y
 * «/board/3», «Tableros».
 */
function sectionOf(path: string) {
  if (path === '/boards' || path.startsWith('/boards/')) return SECTIONS[2];
  if (path === '/filters' || path.startsWith('/filters/')) return SECTIONS[3];
  return SECTIONS.find((s) => s.path === path) ?? SECTIONS[0];
}

/** JR-96: la ruta de las métricas de un tablero con un periodo. */
const metricsUrl = (board: Board, weeks: string) => `/boards/${board.id}/metrics?weeks=${weeks}`;

/** «Tableros Jira» (JR-30 a JR-96): tableros propios sobre varios proyectos de Jira Cloud. Solo lee de Jira. */
export function JiraApp() {
  const { api, path, navigate, setSubtitle, active } = useMiniApp();
  const section = sectionOf(path);
  const [config, setConfig] = useState<ConfigView | null>(null);
  const [boards, setBoards] = useState<Board[] | null>(null);
  const [filters, setFilters] = useState<SavedFilter[] | null>(null);
  /** JR-46: lo consultado de cada tablero, mientras la mini app está montada. */
  const cache = useIssueCache(api);
  /** JR-96: las métricas de cada tablero y periodo, mientras la mini app está montada. */
  const metrics = useBoardCache<BoardMetrics>(api, metricsUrl);
  /** JR-75: el detalle de cada ticket, mientras la mini app está montada. */
  const detail = useDetailCache(api);
  /** JR-38: los iconos de los tipos, mientras la mini app está montada. */
  const icons = useTypeIcons(api);
  /** JR-50, JR-52: los tickets que ya son tareas de Gestask, normalizados con ticketKey. */
  const [gestask, setGestask] = useState<ReadonlySet<string>>(() => new Set());

  // JR-52: al abrirse y cada vez que vuelve a mostrarse; no consulta Jira. Un fallo deja la lista anterior.
  useEffect(() => {
    if (!active) return;
    let current = true;
    api
      .get<{ tickets: string[] }>('/gestask/tickets')
      .then((r) => {
        if (current) setGestask(new Set(r.tickets.map(ticketKey)));
      })
      .catch(() => {});
    return () => {
      current = false;
    };
  }, [active, api]);
  const [error, setError] = useState<string | null>(null);
  /** JR-36: si el editor tiene cambios sin guardar, y adónde se quiere ir mientras se pregunta. */
  const [editorDirty, setEditorDirty] = useState(false);
  const [leavingTo, setLeavingTo] = useState<string | null>(null);
  /** La última subruta de «Configurar tableros», para que el editor siga montado con otra sección a la vista. */
  const [boardsPath, setBoardsPath] = useState('/boards');
  useEffect(() => {
    if (section.path === '/boards') setBoardsPath(path);
  }, [section.path, path]);

  useEffect(() => {
    setSubtitle(section.label);
    return () => setSubtitle(null);
  }, [section.label, setSubtitle]);

  const loadBoards = useCallback(
    () =>
      api
        .get<{ boards: Board[] }>('/boards')
        .then((r) => {
          setBoards(r.boards);
          return r.boards;
        }),
    [api],
  );

  const loadFilters = useCallback(
    () =>
      api.get<{ filters: SavedFilter[] }>('/filters').then((r) => {
        setFilters(r.filters);
        return r.filters;
      }),
    [api],
  );

  // JR-30: sin conexión, abre en «Conexión»; sin tableros, en «Configurar tableros».
  useEffect(() => {
    Promise.all([api.get<ConfigView>('/config'), loadBoards(), loadFilters()])
      .then(([received, list]) => {
        setConfig(received);
        setError(null);
        if (received.missing.length > 0) navigate('/connection', { replace: true });
        else if (list.length === 0 && path === '') navigate('/boards', { replace: true });
      })
      .catch((e: unknown) => setError(errorMessage(e)));
    // Solo al abrir: navigate y path no son dependencias.
  }, [api, loadBoards, loadFilters]);

  // JR-36: si la ruta cambia por otro camino (Atrás y Adelante), ya no hay nada que preguntar.
  useEffect(() => setLeavingTo(null), [path]);

  /** JR-36: salir del editor con cambios sin guardar pregunta antes. */
  const go = useCallback(
    (target: string) => {
      if (editorDirty && target !== path) setLeavingTo(target);
      else navigate(target);
    },
    [editorDirty, navigate, path],
  );

  const configured = config !== null && config.missing.length === 0;
  const ready = config !== null && boards !== null && filters !== null;

  // JR-47: los nombres de los estados de todos los tableros y las personas de lo ya consultado.
  const statusNames = useMemo(() => {
    const names = new Map<string, string>();
    for (const b of boards ?? []) for (const c of b.columns) for (const s of c.statuses) names.set(s.name.toLowerCase(), s.name);
    return [...names.values()].sort((a, b) => a.localeCompare(b, 'es'));
  }, [boards]);
  const people = useMemo(() => {
    const names = new Set<string>();
    for (const data of cache.all()) for (const c of data.columns) for (const i of c.issues) if (i.assignee) names.add(i.assignee);
    return [...names].sort((a, b) => a.localeCompare(b, 'es'));
  }, [cache]);

  return (
    <div className={styles.app}>
      <nav className={styles.tabs} aria-label="Secciones">
        {SECTIONS.map((s) => (
          <button key={s.path} type="button" aria-current={s === section ? 'page' : undefined} onClick={() => go(s.path)}>
            {s.label}
          </button>
        ))}
      </nav>

      {/* JR-53: lo de debajo de las secciones se desplaza; en «Tableros», solo el tablero. */}
      <div className={section.path === '' ? `${styles.body} ${styles.boardBody}` : styles.body}>
        {error && (
          <p className={styles.error} role="alert">
            {error}
          </p>
        )}
        {!ready && !error && <p className={styles.muted}>Cargando…</p>}

        {config && section.path === '/connection' && <Connection config={config} onSaved={setConfig} />}

        {ready && section.path === '' && !configured && (
          <div className={styles.panel}>
            <p>Falta configurar la conexión con Jira.</p>
            <div className={styles.actions}>
              <button type="button" className={styles.primary} onClick={() => navigate('/connection')}>
                Ir a Conexión
              </button>
            </div>
          </div>
        )}
        {ready && section.path === '' && configured && (
          <BoardView
            boards={boards}
            siteUrl={config.siteUrl ?? ''}
            cache={cache}
            filters={filters}
            gestask={gestask}
            detail={detail}
            openKey={ticketOfPath(path)}
            entryBoard={boardOfPath(path)}
            icons={icons}
          />
        )}

        {/* JR-90: sin conexión, lo mismo que en «Tableros». */}
        {ready && section.path === '/metrics' && !configured && (
          <div className={styles.panel}>
            <p>Falta configurar la conexión con Jira.</p>
            <div className={styles.actions}>
              <button type="button" className={styles.primary} onClick={() => navigate('/connection')}>
                Ir a Conexión
              </button>
            </div>
          </div>
        )}
        {ready && section.path === '/metrics' && configured && <MetricsView boards={boards} cache={metrics} filters={filters} />}

        {ready && section.path === '/filters' && (
          <FiltersSection
            filters={filters}
            path={path}
            statusNames={statusNames}
            people={people}
            onChanged={() => {
              loadFilters().catch((e: unknown) => setError(errorMessage(e)));
            }}
          />
        )}

        {/* JR-36: el editor sigue montado al cambiar de sección, para no perder lo escrito. */}
        {ready && (
          <div hidden={section.path !== '/boards'}>
            {!configured && section.path === '/boards' && (
              <p className={styles.notice}>Sin la conexión con Jira no se pueden buscar proyectos ni estados.</p>
            )}
            <BoardsSection
              boards={boards}
              path={section.path === '/boards' ? path : boardsPath}
              leave={go}
              onDirtyChange={setEditorDirty}
              onChanged={() => {
                loadBoards().catch((e: unknown) => setError(errorMessage(e)));
              }}
            />
          </div>
        )}
      </div>

      {leavingTo !== null && (
        <Confirm
          title="Cambios sin guardar"
          action="Salir sin guardar"
          cancel="Seguir editando"
          onAnswer={(yes) => {
            const target = leavingTo;
            setLeavingTo(null);
            if (yes) {
              // Lo no guardado se descarta: el editor se desmonta.
              setEditorDirty(false);
              setBoardsPath('/boards');
              navigate(target);
            }
          }}
        >
          <p>El tablero tiene cambios sin guardar. Si sales, se perderán.</p>
        </Confirm>
      )}
    </div>
  );
}
