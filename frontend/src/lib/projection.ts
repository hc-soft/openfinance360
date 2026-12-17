import type { ProjectedFlowLine } from '../api/types'

/** A flow as listed: rents indexed each year and loan instalments that change are shown as one line, from the first amount to the last. */
export interface FlowGroup extends ProjectedFlowLine { lastAmount: number; count: number }

/** Merges the RENT, LOAN and DCA_YEAR flows of the same property, loan or support (same label and positions) into one line each. */
export function groupFlows(flows: ProjectedFlowLine[]): FlowGroup[] {
  const out: FlowGroup[] = []
  const byKey = new Map<string, FlowGroup>()
  for (const f of flows) {
    const mergeable = f.source === 'RENT' || f.source === 'LOAN' || f.source === 'DCA_YEAR'
    const key = mergeable ? `${f.source}|${f.label ?? ''}|${f.positionId ?? ''}|${f.fromPositionId ?? ''}` : null
    const g = key ? byKey.get(key) : undefined
    if (g) {
      if (f.next < g.next) g.next = f.next
      if (!g.until || (f.until && f.until > g.until)) { g.until = f.until; g.lastAmount = Number(f.amount) }
      g.count++
      continue
    }
    const n: FlowGroup = { ...f, lastAmount: Number(f.amount), count: 1 }
    out.push(n)
    if (key) byKey.set(key, n)
  }
  return out
}
