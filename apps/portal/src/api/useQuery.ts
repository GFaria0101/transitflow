import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError } from "./client";

export interface Query<T> {
  data?: T;
  error?: ApiError;
  loading: boolean;
  reload: () => void;
}

/**
 * Busca simples com recarga. Com {@code pollMs}, repete a busca enquanto {@code keepPolling} for
 * verdadeiro para o último resultado.
 */
export function useQuery<T>(
  load: () => Promise<T>,
  deps: unknown[],
  options: { pollMs?: number; keepPolling?: (data: T) => boolean } = {},
): Query<T> {
  const [data, setData] = useState<T>();
  const [error, setError] = useState<ApiError>();
  const [loading, setLoading] = useState(true);
  const [version, setVersion] = useState(0);
  const optionsRef = useRef(options);
  optionsRef.current = options;

  useEffect(() => {
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | undefined;

    const run = async () => {
      try {
        const result = await load();
        if (cancelled) return;
        setData(result);
        setError(undefined);
        const { pollMs, keepPolling } = optionsRef.current;
        if (pollMs && keepPolling?.(result)) {
          timer = setTimeout(run, pollMs);
        }
      } catch (e) {
        if (cancelled) return;
        setError(e instanceof ApiError ? e : new ApiError(0, undefined, String(e)));
      } finally {
        if (!cancelled) setLoading(false);
      }
    };
    setLoading(true);
    void run();
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
    // As dependências são as informadas por quem chama, mais a versão da recarga
  }, [...deps, version]);

  const reload = useCallback(() => setVersion((v) => v + 1), []);
  return { data, error, loading, reload };
}
