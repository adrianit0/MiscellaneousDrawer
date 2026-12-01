import { useRef, useState } from 'react';
import { Confirm, Dialog } from './Dialog';
import styles from './gestask.module.css';
import { draftOf, isCallCreate, taskPayload, todayIso, type TaskDraft } from './logic';
import {
  CALL_TICKET_TYPE,
  PRIORITIES,
  PR_STATUSES,
  TASK_PR_STATUSES,
  TASK_STATUSES,
  TICKET_TYPES,
  usesTaskWorkflow,
  type Task,
} from './types';

interface Props {
  /** La tarea que se edita, o los valores con los que nace una nueva (GT-35, GT-38). */
  task: Partial<Task>;
  /** GT-44: el valor de `project-call-ticket`; '' si no hay. */
  callTicket: string;
  /** GT-35: el ticket propuesto al crear; '' si no hay numeración o se edita. */
  proposedTicket: string;
  saving: boolean;
  onSave: (payload: Record<string, unknown>) => void;
  onDelete: (id: string) => void;
  onClose: () => void;
}

/** GT-36, GT-39: crear o editar una tarea. Envía los mismos campos que el formulario de la web. */
export function TaskForm({ task, callTicket, proposedTicket, saving, onSave, onDelete, onClose }: Props) {
  const [draft, setDraft] = useState<TaskDraft>(() => draftOf(task));
  // GT-44, GT-45: lo que había antes de elegir Call, para devolverlo al dejarlo, y si la fecha de finalización se tocó.
  const beforeCall = useRef<{ ticket?: string; order?: string }>({});
  const finishedTouched = useRef(false);
  const [deleting, setDeleting] = useState(false);
  const edit = draft.id !== '';
  // GT-36: como en la web, el estado PR solo se cambia si la tarea guardada ya está en Done.
  const prEditable = edit && task.task_status === 'Done';
  const done = edit && draft.task_status === 'Done';
  const callCreate = isCallCreate(draft);
  const prStatuses: readonly string[] = usesTaskWorkflow(draft.ticket_type) ? TASK_PR_STATUSES : PR_STATUSES;

  // Cada cambio parte del borrador pintado, y no de un actualizador, porque switchCall guarda en refs.
  const set = (key: keyof TaskDraft, value: string) => {
    const next = { ...draft, [key]: value };
    // GT-36: al pasar a Done se propone hoy como fecha de finalización.
    if (key === 'task_status' && value === 'Done' && !next.finished_date) next.finished_date = todayIso();
    if (key === 'ticket_type' && usesTaskWorkflow(value) && !(TASK_PR_STATUSES as readonly string[]).includes(next.pr_status)) {
      next.pr_status = TASK_PR_STATUSES[0];
    }
    if (key === 'ticket_type' && value !== draft.ticket_type) switchCall(draft, next);
    // GT-45: la fecha de finalización de una llamada nueva sigue a la de asignación mientras no se toque.
    if (key === 'assigned_date' && isCallCreate(next) && !finishedTouched.current) next.finished_date = value;
    if (key === 'finished_date') finishedTouched.current = true;
    setDraft(next);
  };

  /** GT-44, GT-45: entrar en Call o salir de él cambia el ticket, el estado, la fecha de finalización y el orden. */
  function switchCall(before: TaskDraft, next: TaskDraft) {
    const toCall = next.ticket_type === CALL_TICKET_TYPE;
    const fromCall = before.ticket_type === CALL_TICKET_TYPE;
    if (!toCall && !fromCall) return;

    if (callTicket) {
      if (toCall) {
        if (next.ticket.trim() !== callTicket) beforeCall.current.ticket = next.ticket;
        next.ticket = callTicket;
      } else if (next.ticket.trim() === callTicket) {
        const previous = beforeCall.current.ticket ?? (edit ? undefined : proposedTicket);
        if (previous !== undefined) next.ticket = previous;
        delete beforeCall.current.ticket;
      }
    }

    if (edit) {
      if (toCall && next.task_status !== 'Done') {
        next.task_status = 'Done';
        if (!next.finished_date) next.finished_date = todayIso();
      }
      return;
    }

    finishedTouched.current = false;
    if (toCall) {
      next.finished_date = next.finished_date || next.assigned_date;
      beforeCall.current.order = next.order_points;
      next.order_points = '';
    } else {
      next.finished_date = '';
      if (beforeCall.current.order !== undefined) next.order_points = beforeCall.current.order;
      delete beforeCall.current.order;
    }
  }

  const input = (key: keyof TaskDraft) => ({
    value: draft[key],
    onChange: (e: { target: { value: string } }) => set(key, e.target.value),
  });

  if (deleting) {
    return (
      <Confirm
        title="Eliminar tarea"
        action="Eliminar"
        danger
        onAnswer={(yes) => {
          if (yes) onDelete(draft.id);
          else setDeleting(false);
        }}
      >
        <p>
          ¿Seguro que quieres eliminar «{draft.title || 'Sin título'}»? Esta acción no se puede deshacer.
        </p>
      </Confirm>
    );
  }

  return (
    <Dialog title={edit ? 'Editar tarea' : 'Crear tarea'} eyebrow="Tareas" wide onClose={onClose}>
      <form
        className={styles.formGrid}
        onSubmit={(e) => {
          e.preventDefault();
          if (!saving) onSave(taskPayload(draft, prEditable));
        }}
      >
        <label className={styles.span3}>
          Título
          <input required data-autofocus {...input('title')} />
        </label>
        <label>
          Ticket
          <input {...input('ticket')} />
        </label>
        <label>
          Tipo
          <select {...input('ticket_type')}>
            {TICKET_TYPES.map((t) => (
              <option key={t}>{t}</option>
            ))}
          </select>
        </label>
        <label>
          Prioridad
          <select {...input('priority')}>
            {PRIORITIES.map((p) => (
              <option key={p}>{p}</option>
            ))}
          </select>
        </label>
        <label>
          Fecha asignación
          <input type="date" required {...input('assigned_date')} />
        </label>
        <label>
          Fecha límite
          <input type="date" {...input('limit_date')} />
        </label>
        <label>
          Fecha finalización
          <input type="date" disabled={!done && !callCreate} {...input('finished_date')} />
        </label>
        <label>
          Puntos de esfuerzo
          <input type="number" min={0} {...input('effort_points')} />
        </label>
        <label>
          Puntos de orden
          <input type="number" disabled={callCreate} {...input('order_points')} />
        </label>
        {edit && (
          <label>
            Estado tarea
            <select {...input('task_status')}>
              {TASK_STATUSES.map((s) => (
                <option key={s}>{s}</option>
              ))}
            </select>
          </label>
        )}
        {edit && (
          <label>
            Estado PR
            <select disabled={!prEditable} {...input('pr_status')}>
              {prStatuses.map((s) => (
                <option key={s}>{s}</option>
              ))}
            </select>
          </label>
        )}
        {callCreate && (
          <p className={`${styles.span3} ${styles.muted}`}>
            Las llamadas se registran una vez hechas: se crean en <strong>Done</strong> y pendientes de imputar.
          </p>
        )}
        <label className={styles.span3}>
          Más info
          <textarea rows={4} {...input('more_info')} />
        </label>
        {edit && (
          <div className={`${styles.span3} ${styles.deleteZone}`}>
            <span className={styles.muted}>Eliminar la tarea es permanente: no se puede deshacer.</span>
            <button type="button" className={styles.danger} onClick={() => setDeleting(true)}>
              Eliminar tarea
            </button>
          </div>
        )}
        <div className={`${styles.span3} ${styles.dialogActions}`}>
          <button type="button" onClick={onClose}>
            Cancelar
          </button>
          <button type="submit" className={styles.primary} disabled={saving}>
            Guardar
          </button>
        </div>
      </form>
    </Dialog>
  );
}
