import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'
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

const POLL_MS = 1_500
/** Longest wait for the figures (a large import), after which the page is left as it is. */
const MAX_POLLS = 80
let watching = false

/** Balances and charts are recomputed in the background after a write: refreshes the queries again once it is done. */
async function refreshOnceRecomputed(qc: QueryClient) {
  if (watching) return
  watching = true
  try {
    const pending = async () => ((await api<{ pending?: number }>('GET', '/history/pending')).pending ?? 0) > 0
    if (!(await pending())) return
    for (let i = 0; i < MAX_POLLS; i++) {
      await new Promise((r) => setTimeout(r, POLL_MS))
      if (await pending()) continue
      await qc.invalidateQueries()
      return
    }
  } catch {
    // Not reachable: the figures follow at the next visit of the page.
  } finally {
    watching = false
  }
}

/** Any write: refreshes every cached query on success (figures depend on everything), and again once they are recomputed. */
export function useWrite<V, R = unknown>(fn: (v: V) => Promise<R>, onSuccess?: (r: R) => void) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: fn,
    onSuccess: (r) => {
      qc.invalidateQueries()
      refreshOnceRecomputed(qc)
      onSuccess?.(r)
    },
  })
}
