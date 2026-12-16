import { useMemo } from 'react'
import { useTranslation } from 'react-i18next'
import { useGet } from '../api/hooks'
import type { Operation, OperationCategory } from '../api/types'
import { useApp } from '../lib/app'
import { num, OP_DIGITS } from '../lib/format'

/** Budget categories of the workspace (Income / Expense > Category > Subcategory). */
export function useOperationCategories() {
  const q = useGet<OperationCategory[]>('/categories')
  const list = useMemo(() => q.data ?? [], [q.data])
  const byId = useMemo(() => new Map(list.map((c) => [c.categoryId, c])), [list])
  return { list, byId, loading: q.isLoading }
}

/** "Category › Subcategory" for display. */
export const categoryName = (c: OperationCategory | undefined) => (c ? c.path.replace(':', ' › ') : '')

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
  if (!split) {
    const current = lines[0]?.categoryId ?? null
    return (
      <div className="field">
        {t('cat.category')}
        <div className="split-single">
          <select aria-label={t('cat.category')} value={current ?? ''} onChange={(e) => onChange(e.target.value ? [{ categoryId: Number(e.target.value), amount: '', memo: lines[0]?.memo ?? '' }] : [])}>
            <option value="">{t('cat.none')}</option>
            <CategoryOptions categories={list} current={current} />
          </select>
          <button type="button" className="btn small" onClick={() => onChange([
            { categoryId: current, amount: total ? String(total) : '', memo: '' }, { categoryId: null, amount: '', memo: '' },
          ])}>{t('cat.split')}</button>
        </div>
      </div>
    )
  }
  return (
    <fieldset className="split-lines">
      <legend>{t('cat.splitTitle')}</legend>
      <p className="small muted" style={{ margin: 0 }}>{t('cat.splitHint')}</p>
      {lines.map((l, i) => (
        <div className="split-line" key={i}>
          <select aria-label={`${t('cat.category')} ${i + 1}`} value={l.categoryId ?? ''} onChange={(e) => set(i, { categoryId: e.target.value ? Number(e.target.value) : null })}>
            <option value="">{t('cat.none')}</option>
            <CategoryOptions categories={list} current={l.categoryId} />
          </select>
          <input aria-label={`${t('cat.memo')} ${i + 1}`} placeholder={t('cat.memo')} value={l.memo} onChange={(e) => set(i, { memo: e.target.value })} />
          <input aria-label={`${t('ops.amount')} ${i + 1}`} className="num" inputMode="decimal" type="number" step="any" value={l.amount}
            placeholder={i === lines.length - 1 && rest ? String(rest) : ''} onChange={(e) => set(i, { amount: e.target.value })} />
          <button type="button" className="btn ghost small danger" aria-label={t('app.delete')} onClick={() => onChange(lines.filter((_, j) => j !== i))}>✕</button>
        </div>
      ))}
      <div className="split-foot">
        <button type="button" className="btn small" onClick={() => onChange([...lines, { categoryId: null, amount: rest ? String(rest) : '', memo: '' }])}>+ {t('cat.addLine')}</button>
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
