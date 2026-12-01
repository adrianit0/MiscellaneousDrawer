import { useState } from 'react';
import { ApiError, useMiniApp } from '../../platform';
import styles from './prchecks.module.css';
import { FIELD_LABELS, errorMessage, type ConfigView } from './types';

interface Props {
  config: ConfigView;
  onSaved: (config: ConfigView) => void;
}

/** SP-41: los repositorios, uno por línea; las líneas en blanco se ignoran. */
function lines(text: string): string[] {
  return text
    .split('\n')
    .map((l) => l.trim())
    .filter((l) => l !== '');
}

/**
 * SP-41: el token y los repositorios. El token solo se envía si se escribe y no vuelve a mostrarse. «Probar conexión» lee
 * el usuario y los repositorios con lo guardado (SP-05).
 */
export function Connection({ config, onSaved }: Props) {
  const { api, notify } = useMiniApp();
  const [token, setToken] = useState('');
  const [repositories, setRepositories] = useState(config.repositories.join('\n'));
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ field: string | null; text: string } | null>(null);
  const [tested, setTested] = useState<string | null>(null);

  const dirty = token !== '' || lines(repositories).join('\n') !== config.repositories.join('\n');

  const save = async () => {
    const body: Record<string, unknown> = { repositories: lines(repositories) };
    // SP-03: sin escribirlo se conserva el guardado.
    if (token.trim() !== '') body.token = token.trim();
    setBusy(true);
    setError(null);
    setTested(null);
    try {
      const result = await api.put<ConfigView>('/config', body);
      setToken('');
      setRepositories(result.repositories.join('\n'));
      onSaved(result);
      notify('Conexión guardada.');
    } catch (e) {
      const details = e instanceof ApiError ? (e.details as { field?: string } | null) : null;
      setError({ field: details?.field ?? null, text: errorMessage(e) });
    } finally {
      setBusy(false);
    }
  };

  /** SP-05 */
  const test = async () => {
    setBusy(true);
    setError(null);
    setTested(null);
    try {
      const result = await api.post<{ ok: boolean; user: string; repositories: string[] }>('/connection/test');
      setTested(`Conexión correcta como ${result.user} con ${result.repositories.join(', ')}.`);
    } catch (e) {
      setError({ field: null, text: errorMessage(e) });
    } finally {
      setBusy(false);
    }
  };

  const fieldError = (key: string) =>
    error?.field === key && (
      <small className={styles.error} role="alert">
        {error.text}
      </small>
    );

  return (
    <form
      className={styles.connection}
      aria-label="Conexión"
      onSubmit={(e) => {
        e.preventDefault();
        void save();
      }}
    >
      {config.missing.length > 0 && (
        <p className={styles.notice} role="status">
          Falta configurar: {config.missing.map((k) => FIELD_LABELS[k] ?? k).join(', ')}.
        </p>
      )}
      <fieldset>
        <legend>Bitbucket Cloud</legend>
        <div className={styles.field}>
          <label className={styles.field}>
            <span>Token</span>
            <input
              type="password"
              autoComplete="new-password"
              spellCheck={false}
              value={token}
              aria-invalid={error?.field === 'token' || undefined}
              aria-describedby="prchecks-hint-token"
              onChange={(e) => setToken(e.target.value)}
            />
          </label>
          <small id="prchecks-hint-token" className={styles.muted}>
            {config.tokenSet
              ? 'Hay un token guardado. Escribe otro para cambiarlo.'
              : 'Un token de API de tu cuenta Atlassian, para Bitbucket, con los permisos read:user:bitbucket, read:repository:bitbucket y read:pullrequest:bitbucket. Se crea en id.atlassian.com, en Seguridad → Tokens de API → «Crear token de API con ámbitos». Te vale el de «Reenviar PR».'}
          </small>
          {fieldError('token')}
        </div>
        <div className={styles.field}>
          <label className={styles.field}>
            <span>Repositorios</span>
            <textarea
              rows={5}
              spellCheck={false}
              placeholder="workspace/repositorio"
              value={repositories}
              aria-invalid={error?.field === 'repositories' || undefined}
              aria-describedby="prchecks-hint-repositories"
              onChange={(e) => setRepositories(e.target.value)}
            />
          </label>
          <small id="prchecks-hint-repositories" className={styles.muted}>
            Uno por línea, como en bitbucket.org/&lt;workspace&gt;/&lt;repositorio&gt;. Solo se leen tus PR abiertos: los
            del dueño del token.
          </small>
          {fieldError('repositories')}
        </div>
      </fieldset>
      <div className={styles.actions}>
        <button type="submit" className={styles.primary} disabled={busy}>
          Guardar
        </button>
        <button type="button" disabled={busy || dirty || config.missing.length > 0} onClick={() => void test()}>
          Probar conexión
        </button>
        {dirty && <span className={styles.muted}>Hay cambios sin guardar.</span>}
      </div>
      {tested && (
        <p className={styles.ok} role="status">
          {tested}
        </p>
      )}
      {error && error.field === null && (
        <p className={styles.error} role="alert">
          {error.text}
        </p>
      )}
    </form>
  );
}
