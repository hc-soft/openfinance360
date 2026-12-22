import { useEffect, useMemo, useRef, type KeyboardEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { useGet } from '../api/hooks'
import type { Operation, OperationCategory } from '../api/types'
import { useApp } from '../lib/app'
import { num, OP_DIGITS } from '../lib/format'
import { AmountInput } from './AmountInput'
import { CategoryPicker, categoryName } from './CategoryPicker'

/** Budget categories of the workspace (Income / Expense > Category > Subcategory). */
export function useOperationCategories() {
  const q = useGet<OperationCategory[]>('/categories')
  const list = useMemo(() => q.data ?? [], [q.data])
  const byId = useMemo(() => new Map(list.map((c) => [c.categoryId, c])), [list])
  return { list, byId, loading: q.isLoading }
}

/**
 * Options of a category select, grouped by kind: categories, then their subcategories indented.
 * Inactive categories are left out unless one is the current value.
 */
export function CategoryOptions({ categories, current }: { categories: OperationCategory[]; current?: number | null }) {
  const { t } = useTranslation()
  const shown = categories.filter((c) => c.active || c.categoryId === current)
  return (
    <>
      {(['EXPENSE', 'INCOME'] as const).map((kind) => (
        <optgroup key={kind} label={t(`cat.${kind}`)}>
          {shown.filter((c) => c.kind === kind && c.parentId == null).flatMap((c) => [
            <option key={c.categoryId} value={c.categoryId}>{c.name}</option>,
            ...shown.filter((s) => s.parentId === c.categoryId).map((s) => (
              <option key={s.categoryId} value={s.categoryId}>{c.name} › {s.name}</option>
            )),
          ])}
        </optgroup>
      ))}
    </>
  )
}

/** A category line being edited. The amount is in the direction of the operation: negative for the other way. */
export interface SplitLine { categoryId: number | null; amount: string; memo: string }

/** Lines of an operation as edited in the form (amounts in the operation's direction). */
export function splitLines(op: Operation | undefined): SplitLine[] {
  const sign = op && num(op.amount) < 0 ? -1 : 1
  return (op?.splits ?? []).map((s) => ({ categoryId: s.categoryId, amount: String(num(s.amount) * sign), memo: s.memo ?? '' }))
}

const round2 = (v: number) => Math.round(v * 100) / 100

/**
 * Category of an operation, Microsoft Money style: one category, or "Split" over several lines,
 * each with an amount; a negative line goes the other way (a refund within a purchase).
 */
export function SplitEditor({ lines, onChange, total, currency }: { lines: SplitLine[]; onChange: (l: SplitLine[]) => void; total: number; currency?: string }) {
  const app = useApp()
  const { t } = useTranslation()
  const { list } = useOperationCategories()
  const split = lines.length > 1
  const sum = round2(lines.reduce((a, l) => a + (parseFloat(l.amount) || 0), 0))
  const rest = round2(total - sum)
  const set = (i: number, patch: Partial<SplitLine>) => onChange(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)))
  // The field to continue in once the lines have changed (split, line added or removed).
  const root = useRef<HTMLDivElement & HTMLFieldSetElement>(null)
  const next = useRef<{ line: number; field: 'category' | 'amount' } | null>(null)
  useEffect(() => {
    if (!next.current) return
    const { line, field } = next.current
    next.current = null
    const input = root.current?.querySelectorAll<HTMLInputElement>(field === 'category' ? '[role="combobox"]' : 'input.num')[line]
    input?.focus()
    input?.select()
  }, [lines])
  const go = (line: number, field: 'category' | 'amount', l: SplitLine[]) => { next.current = { line, field }; onChange(l) }
  const addLine = () => go(lines.length, 'category', [...lines, { categoryId: null, amount: rest ? String(rest) : '', memo: '' }])
  /** Enter on an amount while something is left: puts it on the next empty line, or on a new one. At zero, Enter saves. */
  const onAmountKey = (e: KeyboardEvent) => {
    if (e.key !== 'Enter' || e.ctrlKey || e.metaKey || !total || !rest || !(e.target as HTMLInputElement).checkValidity()) return
    e.preventDefault()
    const free = lines.findIndex((l) => l.amount === '')
    if (free < 0) addLine()
    else go(free, 'category', lines.map((l, j) => (j === free ? { ...l, amount: String(rest) } : l)))
  }
  if (!split) {
    const current = lines[0]?.categoryId ?? null
    return (
      <div className="field" ref={root}>
        {t('cat.category')}
        <div className="split-single">
          <CategoryPicker label={t('cat.category')} categories={list} value={current} onChange={(id) => onChange(id ? [{ categoryId: id, amount: '', memo: lines[0]?.memo ?? '' }] : [])} />
          <button type="button" className="btn small" onClick={() => go(0, current ? 'amount' : 'category', [
            { categoryId: current, amount: total ? String(total) : '', memo: '' }, { categoryId: null, amount: '', memo: '' },
          ])}>{t('cat.split')}</button>
        </div>
      </div>
    )
  }
  return (
    <fieldset className="split-lines" ref={root}>
      <legend>{t('cat.splitTitle')}</legend>
      <p className="small muted" style={{ margin: 0 }}>{t('cat.splitHint')}</p>
      {lines.map((l, i) => (
        <div className="split-line" key={i}>
          <CategoryPicker label={`${t('cat.category')} ${i + 1}`} categories={list} value={l.categoryId} onChange={(id) => set(i, { categoryId: id })} />
          <input className="memo" aria-label={`${t('cat.memo')} ${i + 1}`} placeholder={t('cat.memo')} value={l.memo} onChange={(e) => set(i, { memo: e.target.value })} />
          <AmountInput aria-label={`${t('ops.amount')} ${i + 1}`} className="num" allowNegative value={l.amount}
            placeholder={i === lines.length - 1 && rest ? String(rest) : ''} onChange={(v) => set(i, { amount: v })} onKeyDown={onAmountKey} />
          <button type="button" className="btn ghost small danger" aria-label={t('app.delete')} onClick={() => go(Math.max(0, i - 1), 'category', lines.filter((_, j) => j !== i))}>✕</button>
        </div>
      ))}
      <div className="split-foot">
        <button type="button" className="btn small" onClick={addLine}>+ {t('cat.addLine')}</button>
        <span className={`small num ${rest ? 'loss' : 'muted'}`}>
          {rest ? t('cat.remaining', { amount: app.fmt.money(rest, currency, OP_DIGITS) }) : t('cat.balanced')}
        </span>
      </div>
    </fieldset>
  )
}

/**
 * Lines to send for an operation of signed amount [signed], or null when nothing changed
 * (no line before, none now). An empty last amount takes what is left.
 */
export function splitsBody(lines: SplitLine[], signed: number | null) {
  const kept = lines.filter((l) => l.categoryId != null || l.amount !== '' || l.memo !== '')
  if (kept.length === 0) return []
  const sign = signed != null && signed < 0 ? -1 : 1
  if (kept.length === 1) return [{ categoryId: kept[0].categoryId, amount: null, memo: kept[0].memo || null }]
  const magnitude = Math.abs(signed ?? 0)
  const known = kept.slice(0, -1).reduce((a, l) => a + (parseFloat(l.amount) || 0), 0)
  return kept.map((l, i) => {
    const a = l.amount !== '' ? parseFloat(l.amount) : i === kept.length - 1 ? round2(magnitude - known) : 0
    return { categoryId: l.categoryId, amount: round2(a * sign), memo: l.memo || null }
  })
}

/** Short category text of an operation for tables: the category, or "Split (n)". */
export function OperationCategoryLabel({ op }: { op: Operation }) {
  const { t } = useTranslation()
  const { byId } = useOperationCategories()
  const lines = op.splits ?? []
  if (lines.length === 0) return null
  if (lines.length === 1) return <>{categoryName(byId.get(lines[0].categoryId ?? -1)) || t('cat.none')}</>
  const title = lines.map((l) => `${categoryName(byId.get(l.categoryId ?? -1)) || t('cat.none')} : ${num(l.amount).toFixed(2)}`).join('\n')
  return <span title={title}>{t('cat.splitN', { count: lines.length })}</span>
}
