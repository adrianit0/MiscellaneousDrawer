import { useEffect, useRef, type ReactNode } from 'react';
import styles from './worklog.module.css';
import { STATUS_LABELS, shownDate, type Entry } from './types';

interface TableProps {
  entries: Entry[];
  siteUrl: string | null;
  label: string;
  onCancel?: (entry: Entry) => void;
  onRetry?: (entry: Entry) => void;
}

/** RT-42, RT-47: los registros con su ticket enlazado, su tiempo, su fecha, su comentario y su estado. */
export function EntriesTable({ entries, siteUrl, label, onCancel, onRetry }: TableProps) {
  const actions = onCancel !== undefined || onRetry !== undefined;
  return (
    <table className={styles.table} aria-label={label}>
      <thead>
        <tr>
          <th>Ticket</th>
          <th>Tiempo</th>
          <th>Fecha</th>
          <th>Comentario</th>
          <th>Estado</th>
          {actions && (
            <th>
              <span className={styles.hidden}>Acciones</span>
            </th>
          )}
        </tr>
      </thead>
      <tbody>
        {entries.map((e) => (
          <tr key={e.id}>
            <td>{siteUrl ? <a href={`${siteUrl}/browse/${e.ticket}`}>{e.ticket}</a> : e.ticket}</td>
            <td>{e.timeSpent}</td>
            <td>{shownDate(e.date)}</td>
            <td className={styles.comment}>{e.comment}</td>
            <td>
              <span className={styles.status} data-status={e.status}>
                {STATUS_LABELS[e.status]}
              </span>
              {e.message && <div className={styles.message}>{e.message}</div>}
            </td>
            {actions && (
              <td className={styles.rowActions}>
                {onCancel && e.status === 'pending' && (
                  <button type="button" onClick={() => onCancel(e)}>
                    Cancelar
                  </button>
                )}
                {onRetry && (e.status === 'failed' || e.status === 'unknown') && (
                  <button type="button" onClick={() => onRetry(e)}>
                    Volver a intentar
                  </button>
                )}
              </td>
            )}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** U-05: diálogo para confirmar una acción. Esc y «Cancelar» lo cierran sin hacer nada. */
export function Confirm({
  title,
  action,
  onAnswer,
  children,
}: {
  title: string;
  action: string;
  onAnswer: (yes: boolean) => void;
  children: ReactNode;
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
