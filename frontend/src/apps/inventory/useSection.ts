import { useCallback, useEffect, useState } from 'react';
import { useMiniApp } from '../../platform';
import { errorMessage } from './types';

/** IN-20, IN-21: los datos de una sección, que se piden al abrirla y cada vez que vuelve a mostrarse. */
export function useSection<T>(path: string): { data: T | null; error: string | null; reload: () => void } {
  const { api, active } = useMiniApp();
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setData(await api.get<T>(path));
      setError(null);
    } catch (e) {
      setError(errorMessage(e));
    }
  }, [api, path]);

  useEffect(() => {
    if (active) void load();
  }, [active, load]);

  return { data, error, reload: () => void load() };
}
