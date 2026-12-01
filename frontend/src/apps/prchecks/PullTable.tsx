import styles from './prchecks.module.css';
import {
  CHECKS,
  CHECK_LABELS,
  STATE_LABELS,
  STATUSES,
  STATUS_LABELS,
  formatDate,
  type Check,
  type Pull,
  type Status,
} from './types';

interface Props {
  label: string;
  pulls: Pull[];
  /** SP-44: el historial, con el estado y la fecha de cierre y «Quitar». */
  history?: boolean;
  onMark: (pull: Pull, check: Check, status: Status) => void;
  onRemove?: (pull: Pull) => void;
}

/** SP-42, SP-44: los PR con una columna por comprobación, cada una con el color de su estado (SP-20). */
export function PullTable({ label, pulls, history = false, onMark, onRemove }: Props) {
  return (
    <div className={styles.tableWrap}>
      <table className={styles.table} aria-label={label}>
        <thead>
          <tr>
            <th>PR</th>
            {history && <th>Cierre</th>}
            {CHECKS.map((c) => (
              <th key={c}>{CHECK_LABELS[c]}</th>
            ))}
            {history && <th aria-label="Acciones" />}
          </tr>
        </thead>
        <tbody>
          {pulls.map((p) => (
            <tr key={p.id} data-ready={p.ready}>
              <td>
                <div className={styles.title}>
                  {p.link ? (
                    <a href={p.link} target="_blank" rel="noreferrer">
                      {p.title}
                    </a>
                  ) : (
                    p.title
                  )}
                  {p.ready && <span className={styles.ready}>Listo</span>}
                </div>
                <div className={styles.meta}>
                  {p.repository} #{p.number}
                  {p.sourceBranch && (
                    <span className={styles.mono}>
                      {' '}
                      · {p.sourceBranch} → {p.destinationBranch ?? '—'}
                    </span>
                  )}
                </div>
              </td>
              {history && (
                <td>
                  <div>{STATE_LABELS[p.state] ?? p.state}</div>
                  <div className={styles.meta}>{formatDate(p.closedAt)}</div>
                </td>
              )}
              {CHECKS.map((c) => (
                <td key={c}>
                  <select
                    className={styles.status}
                    data-status={p.checks[c]}
                    aria-label={`${CHECK_LABELS[c]} de ${p.repository} #${p.number}`}
                    value={p.checks[c]}
                    onChange={(e) => onMark(p, c, e.target.value as Status)}
                  >
                    {STATUSES.map((s) => (
                      <option key={s} value={s}>
                        {STATUS_LABELS[s]}
                      </option>
                    ))}
                  </select>
                </td>
              ))}
              {history && (
                <td>
                  <button type="button" onClick={() => onRemove?.(p)} aria-label={`Quitar ${p.repository} #${p.number}`}>
                    Quitar
                  </button>
                </td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
