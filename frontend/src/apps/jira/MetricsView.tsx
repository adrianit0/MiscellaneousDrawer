import { useEffect, useMemo, type ReactNode } from 'react';
import { useAppState, useMiniApp } from '../../platform';
import { BoardTabs, FilterStrip } from './BoardView';
import { passes, type SavedFilter } from './filters';
import type { BoardCache } from './issueCache';
import { flowMetrics, formatDays, formatOne, type FlowMetrics, type Summary } from './metrics';
import styles from './jira.module.css';
import {
  DEFAULT_PERIOD,
  formatTime,
  MAX_ISSUES,
  PERIODS,
  ticketPath,
  UNASSIGNED,
  type Board,
  type BoardMetrics,
  type Period,
} from './types';

interface Props {
  boards: Board[];
  /** JR-96 */
  cache: BoardCache<BoardMetrics>;
  /** JR-48 */
  filters: SavedFilter[];
}

/** JR-93: el primer día de una semana, DD/MM en la hora local. */
const dayMonth = (date: Date) =>
  `${String(date.getDate()).padStart(2, '0')}/${String(date.getMonth() + 1).padStart(2, '0')}`;

/** JR-92, JR-95: lo que se ve sin columna de inicio. */
function NeedsStart({ board }: { board: Board }) {
  const { navigate } = useMiniApp();
  return (
    <div className={styles.actions}>
      <span className={styles.muted}>Marca en el editor la columna en la que empieza el trabajo</span>
      <button type="button" onClick={() => navigate(`/boards/${board.id}`)}>
        Revisar el tablero
      </button>
    </div>
  );
}

/** JR-92: una cifra con su mediana, su percentil 85 y su número de tickets. */
function Figure({ title, value, children }: { title: string; value: Summary | null; children?: ReactNode }) {
  return (
    <section className={styles.figure} aria-label={title}>
      <h4>{title}</h4>
      {children ??
        (value === null ? (
          <p className={styles.muted}>Sin tickets terminados</p>
        ) : (
          <>
            <p className={styles.figureValue}>{formatDays(value.median)}</p>
            <p className={styles.muted}>Mediana</p>
            <p>
              <strong>{formatDays(value.p85)}</strong> <span className={styles.muted}>percentil 85</span>
            </p>
            <p className={styles.muted}>{value.count === 1 ? '1 ticket' : `${value.count} tickets`}</p>
          </>
        ))}
    </section>
  );
}

/** JR-93: una barra por semana, con su número escrito. */
function Throughput({ metrics }: { metrics: FlowMetrics }) {
  const max = Math.max(...metrics.weeks.map((w) => w.count), 0);
  return (
    <section className={styles.panel} aria-label="Rendimiento">
      <h3 className={styles.metricTitle}>Rendimiento</h3>
      <p>
        <strong>{metrics.total}</strong> <span className={styles.muted}>terminados</span> ·{' '}
        <strong>{formatOne(metrics.perWeek)}</strong> <span className={styles.muted}>por semana</span>
      </p>
      <ol className={styles.weekBars} aria-label="Terminados por semana">
        {metrics.weeks.map((w) => (
          <li key={w.start.getTime()} title={`Semana del ${dayMonth(w.start)}: ${w.count} terminados`}>
            {/* El número, justo encima de su barra. */}
            <span className={styles.weekTrack}>
              <span className={styles.barValue}>{w.count}</span>
              {w.count > 0 && <span className={styles.weekBar} style={{ height: `calc((100% - 20px) * ${w.count / max})` }} />}
            </span>
            <span className={styles.muted}>{dayMonth(w.start)}</span>
          </li>
        ))}
      </ol>
    </section>
  );
}

/** JR-94: una fila por columna, con la mediana de días y una barra proporcional a la mayor. */
function ColumnTimes({ metrics }: { metrics: FlowMetrics }) {
  const max = Math.max(...metrics.columns.map((c) => c.median ?? 0), 0);
  return (
    <section className={styles.panel} aria-label="Tiempo en cada columna">
      <h3 className={styles.metricTitle}>Tiempo en cada columna</h3>
      <p className={styles.muted}>Mediana de los días de los terminados que pasaron por cada columna.</p>
      <table className={styles.columnTimes}>
        <thead>
          <tr>
            <th scope="col">Columna</th>
            <th scope="col">Mediana</th>
            <th scope="col">Tickets</th>
            <th scope="col">
              <span className={styles.hidden}>Barra</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {metrics.columns.map((c) => (
            <tr key={c.name}>
              <th scope="row">{c.name}</th>
              <td>{c.median === null ? '—' : formatDays(c.median)}</td>
              <td>{c.count}</td>
              <td className={styles.barCell} aria-hidden="true">
                {c.median !== null && max > 0 && (
                  <span className={styles.columnBar} style={{ width: `${Math.max((c.median / max) * 100, 1)}%` }} />
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}

/** JR-95: los tickets en curso, del que empezó antes al que empezó después. */
function AgingTable({ metrics, board, startless }: { metrics: FlowMetrics; board: Board; startless: boolean }) {
  const { navigate } = useMiniApp();
  return (
    <section className={styles.panel} aria-label="Envejecimiento">
      <h3 className={styles.metricTitle}>Envejecimiento</h3>
      {startless && <NeedsStart board={board} />}
      {!startless && metrics.aging.length === 0 && <p className={styles.muted}>No hay tickets en curso</p>}
      {!startless && metrics.aging.length > 0 && (
        <table className={styles.aging}>
          <thead>
            <tr>
              <th scope="col">Clave</th>
              <th scope="col">Resumen</th>
              <th scope="col">Columna</th>
              <th scope="col">Asignado</th>
              <th scope="col">Días en curso</th>
              <th scope="col">Días en la columna</th>
            </tr>
          </thead>
          <tbody>
            {metrics.aging.map((row) => (
              <tr key={row.issue.key} data-over={row.over || undefined}>
                <td>
                  <button type="button" className={styles.keyButton} onClick={() => navigate(ticketPath(row.issue.key))}>
                    {row.issue.key}
                  </button>
                </td>
                <td>{row.issue.summary}</td>
                <td>{row.column}</td>
                <td>{row.issue.assignee ?? UNASSIGNED}</td>
                <td>
                  {formatDays(row.daysInProgress)}
                  {row.over && <span className={styles.overLabel}> · Más que el 85 % de los ciclos</span>}
                </td>
                <td>{formatDays(row.daysInColumn)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

/** JR-90 a JR-96: las métricas de flujo del tablero elegido, con el filtro activo y el periodo elegido. */
export function MetricsView({ boards, cache, filters }: Props) {
  const { active, navigate } = useMiniApp();
  const [chosen, setChosen] = useAppState<number | null>('board', null);
  const [activeFilter, setActiveFilter] = useAppState<number | null>('filter', null);
  const [stored, setPeriod] = useAppState<number>('period', DEFAULT_PERIOD);
  const period: Period = (PERIODS as readonly number[]).includes(stored) ? (stored as Period) : DEFAULT_PERIOD;
  const variant = String(period);

  const board = boards.find((b) => b.id === chosen) ?? boards[0];
  const filter = filters.find((f) => f.id === activeFilter) ?? null;

  // JR-96: solo si nunca se consultó con este periodo o cambió su configuración. Oculta, no consulta (N-05).
  const needs = board ? cache.needs(board, variant) : false;
  useEffect(() => {
    if (active && board && needs) cache.load(board, variant);
  }, [active, board, needs, cache, variant]);

  const shown = board ? cache.data(board, variant) : null;
  const loading = board ? cache.loading(board, variant) : false;
  const error = board ? cache.error(board, variant) : null;

  // JR-91: el filtro guardado activo, sin consultar Jira.
  const metrics = useMemo(() => {
    if (!shown) return null;
    const now = new Date();
    return flowMetrics(shown, filter ? shown.issues.filter((i) => passes(i, filter, now)) : shown.issues);
  }, [shown, filter]);

  if (!board) {
    return (
      <div className={styles.panel}>
        <p>Todavía no hay ningún tablero.</p>
        <div className={styles.actions}>
          <button type="button" className={styles.primary} onClick={() => navigate('/boards/new')}>
            Crear un tablero
          </button>
        </div>
      </div>
    );
  }

  const startless = shown ? shown.startColumn === null : !board.columns.some((c) => c.start);

  return (
    <section className={styles.metrics} aria-label="Métricas">
      <BoardTabs boards={boards} chosen={board.id} onChoose={setChosen} />
      <FilterStrip filters={filters} active={filter} onChoose={setActiveFilter} />

      <div className={styles.toolbar}>
        <label className={styles.inline}>
          <span>Periodo</span>
          <select value={period} onChange={(e) => setPeriod(Number(e.target.value))}>
            {PERIODS.map((p) => (
              <option key={p} value={p}>
                {p} semanas
              </option>
            ))}
          </select>
        </label>
        <span className={styles.spacer} />
        {loading && (
          <span className={styles.muted} role="status">
            Cargando…
          </span>
        )}
        {!loading && shown && <span className={styles.muted}>Actualizado a las {formatTime(shown.fetchedAt)}</span>}
        <button type="button" disabled={loading} onClick={() => cache.load(board, variant)}>
          Actualizar
        </button>
      </div>

      {error && !loading && (
        <div className={styles.panel} role="alert">
          <p className={styles.error}>{error}</p>
          <div className={styles.actions}>
            <button type="button" onClick={() => cache.load(board, variant)}>
              Reintentar
            </button>
          </div>
        </div>
      )}
      {shown?.truncated && <p className={styles.notice}>Se calculan con los {MAX_ISSUES} tickets más recientes.</p>}

      {metrics && (
        <>
          <section className={styles.panel} aria-label="Entrega y ciclo">
            <h3 className={styles.metricTitle}>Entrega y ciclo</h3>
            <div className={styles.figures}>
              <Figure title="Entrega" value={metrics.lead} />
              <Figure title="Ciclo" value={metrics.cycle}>
                {startless ? <NeedsStart board={board} /> : undefined}
              </Figure>
            </div>
          </section>
          <Throughput metrics={metrics} />
          <ColumnTimes metrics={metrics} />
          <AgingTable metrics={metrics} board={board} startless={startless} />
        </>
      )}
    </section>
  );
}
