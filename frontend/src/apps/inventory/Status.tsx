import styles from './inventory.module.css';

/** IN-20: el error de la carga con «Reintentar», o que todavía se está cargando. */
export function Status({ loaded, error, onRetry }: { loaded: boolean; error: string | null; onRetry: () => void }) {
  if (error) {
    return (
      <div className={styles.error} role="alert">
        <span>{error}</span>
        <button type="button" onClick={onRetry}>
          Reintentar
        </button>
      </div>
    );
  }
  return loaded ? null : <p className={styles.muted}>Cargando…</p>;
}
