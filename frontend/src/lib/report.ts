import type { Report, ReportFigures, ReportItem, ReportSection } from '../api/types'
import { num } from './format'
import type { SheetRow } from './sheet'

export interface ReportRow {
  kind: 'group' | 'section' | 'line' | 'total'
  /** Section (account, class…) the row belongs to, and its detail (support, property…). */
  label: string
  detail?: string
  from: number
  to: number
  /** Absent for properties and loans: only their value is known. */
  flows?: number
  income?: number
  capital?: number
  fees?: number
  pct?: number | null
}

export interface ReportNames {
  section: (s: ReportSection) => string
  cards: string
  financial: string
  properties: string
  loans: string
  total: string
}

const figures = (f: ReportFigures) => ({
  from: num(f.fromValue), to: num(f.toValue), flows: num(f.flows), income: num(f.income), capital: num(f.capital), fees: num(f.fees),
  pct: f.pct == null ? null : num(f.pct),
})

/**
 * The rows of the report, for the page as for the exports. With [detail], the supports of each section are listed
 * (an account made of one support only stands for itself).
 */
export function reportRows(r: Report, names: ReportNames, detail: boolean, byAccount: boolean): ReportRow[] {
  const rows: ReportRow[] = []
  const add = (s: ReportSection, label: string, perAccount: boolean) => {
    rows.push({ kind: 'section', label, ...figures(s.figures) })
    if (!detail || (perAccount && s.lines.length < 2)) return
    for (const l of s.lines) {
      rows.push({ kind: 'line', label, detail: perAccount ? l.assetName : `${l.accountName} › ${l.assetName}`, ...figures(l.figures) })
    }
  }
  for (const s of r.sections) add(s, names.section(s), byAccount)
  if (r.cards) add(r.cards, names.cards, false)
  rows.push({ kind: 'total', label: names.financial, ...figures(r.financial) })
  const items = (title: string, list: ReportItem[], sign: 1 | -1) => {
    if (list.length === 0) return
    const sum = (v: (i: ReportItem) => number) => sign * list.reduce((a, i) => a + v(i), 0)
    rows.push({ kind: 'group', label: title, from: sum((i) => num(i.fromValue)), to: sum((i) => num(i.toValue)) })
    for (const i of list) rows.push({ kind: 'line', label: title, detail: i.name, from: sign * num(i.fromValue), to: sign * num(i.toValue) })
  }
  items(names.properties, r.properties, 1)
  items(names.loans, r.loans, -1)
  if (r.properties.length || r.loans.length) rows.push({ kind: 'total', label: names.total, from: num(r.totalFrom), to: num(r.totalTo) })
  return rows
}

/** Change as a share of the first amount; none from nothing. */
export const changePct = (row: ReportRow) => (Math.abs(row.from) < 0.005 ? null : (row.to - row.from) / Math.abs(row.from))

const cents = (v: number) => Math.round(v * 100) / 100

export function sheetRows(rows: ReportRow[], headers: string[], withFees: boolean): SheetRow[] {
  const money = (v: number | undefined) => (v == null ? null : cents(v))
  const share = (v: number | null | undefined) => (v == null ? null : { pct: v })
  return [
    { cells: headers, bold: true },
    ...rows.map((r) => ({
      bold: r.kind !== 'line',
      cells: [
        r.label, r.detail ?? '', cents(r.from), cents(r.to), cents(r.to - r.from), share(changePct(r)),
        money(r.flows), money(r.income), money(r.capital), ...(withFees ? [money(r.fees)] : []), share(r.pct),
      ],
    })),
  ]
}
