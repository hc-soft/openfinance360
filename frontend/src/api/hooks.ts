import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, currentWorkspace } from './client'

/** GET with caching; the workspace is part of the cache key. */
export function useGet<T>(path: string | null, opts: { refetchInterval?: number } = {}) {
  return useQuery({
    queryKey: [currentWorkspace(), path],
    queryFn: () => api<T>('GET', path!),
    enabled: path != null,
    ...opts,
  })
}

/** Any write: refreshes every cached query on success (figures depend on everything). */
export function useWrite<V, R = unknown>(fn: (v: V) => Promise<R>, onSuccess?: (r: R) => void) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: fn,
    onSuccess: (r) => {
      qc.invalidateQueries()
      onSuccess?.(r)
    },
  })
}
