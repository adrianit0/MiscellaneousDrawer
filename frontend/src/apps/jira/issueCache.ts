import { useCallback, useMemo, useRef, useState } from 'react';
import type { AppApi } from '../../platform';
import { errorMessage, type Board, type BoardIssues } from './types';

/**
 * JR-46, JR-96: lo consultado de cada tablero (y, en las métricas, de cada periodo), en la memoria de la mini app
 * mientras está montada. Cada entrada recuerda la configuración del tablero con la que se consultó: si cambia en el
 * editor, ya no vale y se vuelve a consultar.
 */
export interface BoardCache<T> {
  /** Lo último consultado, aunque sea de una configuración anterior (JR-44: se conserva mientras carga). */
  data(board: Board, variant?: string): T | null;
  /** Si hay que consultarlo: nunca consultado, o con otra configuración, y sin consulta ni error para la actual. */
  needs(board: Board, variant?: string): boolean;
  loading(board: Board, variant?: string): boolean;
  error(board: Board, variant?: string): string | null;
  load(board: Board, variant?: string): void;
  /** Todo lo consultado, de todos los tableros. */
  all(): T[];
}

/** JR-46 */
export type IssueCache = BoardCache<BoardIssues>;

/** La configuración que cuenta para la consulta: si cambia, lo guardado ya no vale. */
const snapshotOf = (board: Board) => JSON.stringify(board);

/** Una entrada por tablero y variante (el periodo de las métricas; vacía en el tablero). */
const entryKey = (board: Board, variant: string) => `${board.id}|${variant}`;

interface Entry<T> {
  snapshot: string;
  data: T;
}

/** JR-46, JR-96: la caché de una consulta por tablero; url da la ruta de cada tablero y variante. */
export function useBoardCache<T>(api: AppApi, url: (board: Board, variant: string) => string): BoardCache<T> {
  const [entries, setEntries] = useState<Record<string, Entry<T>>>({});
  /** Por entrada, la configuración de la consulta en marcha. */
  const [pending, setPending] = useState<Record<string, string>>({});
  const [errors, setErrors] = useState<Record<string, { snapshot: string; message: string }>>({});
  const request = useRef<Record<string, number>>({});
  const counter = useRef(0);
  const urlRef = useRef(url);
  urlRef.current = url;

  const load = useCallback(
    (board: Board, variant = '') => {
      const key = entryKey(board, variant);
      const snapshot = snapshotOf(board);
      const mine = ++counter.current;
      request.current[key] = mine;
      setPending((p) => ({ ...p, [key]: snapshot }));
      const settle = () => {
        setPending((p) => {
          const next = { ...p };
          delete next[key];
          return next;
        });
      };
      api
        .get<T>(urlRef.current(board, variant))
        .then((data) => {
          if (request.current[key] !== mine) return;
          setEntries((e) => ({ ...e, [key]: { snapshot, data } }));
          setErrors((e) => {
            const next = { ...e };
            delete next[key];
            return next;
          });
          settle();
        })
        .catch((e: unknown) => {
          if (request.current[key] !== mine) return;
          setErrors((all) => ({ ...all, [key]: { snapshot, message: errorMessage(e) } }));
          settle();
        });
    },
    [api],
  );

  return useMemo<BoardCache<T>>(
    () => ({
      data: (board, variant = '') => entries[entryKey(board, variant)]?.data ?? null,
      needs: (board, variant = '') => {
        const key = entryKey(board, variant);
        const snapshot = snapshotOf(board);
        return entries[key]?.snapshot !== snapshot && pending[key] !== snapshot && errors[key]?.snapshot !== snapshot;
      },
      loading: (board, variant = '') => entryKey(board, variant) in pending,
      error: (board, variant = '') => errors[entryKey(board, variant)]?.message ?? null,
      load,
      all: () => Object.values(entries).map((e) => e.data),
    }),
    [entries, pending, errors, load],
  );
}

const issuesUrl = (board: Board) => `/boards/${board.id}/issues`;

/** JR-46: los tickets de cada tablero. */
export function useIssueCache(api: AppApi): IssueCache {
  return useBoardCache<BoardIssues>(api, issuesUrl);
}
