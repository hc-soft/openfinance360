import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from 'react'
import { useTranslation } from 'react-i18next'
import type { OperationCategory } from '../api/types'

/** "Category › Subcategory" for display. */
export const categoryName = (c: OperationCategory | undefined) => (c ? c.path.replace(':', ' › ') : '')

/** Without case nor accents, split into words. */
const words = (s: string) => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean)

/**
 * Categories matching what is typed: every typed word starts a word of the category or subcategory.
 * Best first: the name itself starts with the text, then one of its words does, then the parent category matches.
 */
export function searchCategories(list: OperationCategory[], query: string): OperationCategory[] {
  const q = words(query)
  if (q.length === 0) return list
  const starts = (ws: string[], x: string) => ws.some((w) => w.startsWith(x))
  return list
    .map((c, i) => {
      const own = words(c.name)
      if (!q.every((x) => starts(words(c.path), x))) return null
      return { c, i, rank: own.join(' ').startsWith(q.join(' ')) ? 0 : q.every((x) => starts(own, x)) ? 1 : 2 }
    })
    .filter((x) => x != null)
    .sort((a, b) => a.rank - b.rank || a.i - b.i)
    .map((x) => x.c)
}

/** Expenses then income; each category followed by its subcategories. Inactive ones only if currently chosen. */
function ordered(categories: OperationCategory[], current: number | null) {
  const shown = categories.filter((c) => c.active || c.categoryId === current)
  return (['EXPENSE', 'INCOME'] as const).flatMap((kind) => shown.filter((c) => c.kind === kind && c.parentId == null)
    .flatMap((c) => [c, ...shown.filter((s) => s.parentId === c.categoryId)]))
}

/**
 * Category chosen by typing the start of its name. Down/Up move in the list, Enter or Tab take the highlighted
 * one, Escape closes the list; an emptied field means no category.
 */
export function CategoryPicker({ categories, value, onChange, label }: { categories: OperationCategory[]; value: number | null; onChange: (id: number | null) => void; label: string }) {
  const { t } = useTranslation()
  const id = useId()
  const input = useRef<HTMLInputElement>(null)
  const panel = useRef<HTMLUListElement>(null)
  const [open, setOpen] = useState(false)
  // What is being typed; null shows the chosen category.
  const [query, setQuery] = useState<string | null>(null)
  const [active, setActive] = useState(0)
  const all = useMemo(() => ordered(categories, value), [categories, value])
  const searching = query != null && query.trim() !== ''
  const options = useMemo<(OperationCategory | null)[]>(() => (searching ? searchCategories(all, query!) : [null, ...all]), [all, searching, query])
  const chosen = categories.find((c) => c.categoryId === value)

  useEffect(() => {
    if (open) panel.current?.querySelector('[aria-selected="true"]')?.scrollIntoView?.({ block: 'nearest' })
  }, [open, active])
  useEffect(() => { if (open) panel.current?.scrollIntoView?.({ block: 'nearest' }) }, [open])

  const show = () => {
    setActive(Math.max(0, [null, ...all].findIndex((c) => (c?.categoryId ?? null) === value)))
    setOpen(true)
  }
  const close = () => { setOpen(false); setQuery(null) }
  const pick = (c: OperationCategory | null) => {
    if ((c?.categoryId ?? null) !== value) onChange(c?.categoryId ?? null)
    close()
  }
  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault()
      if (!open) show()
      else if (options.length) setActive((active + (e.key === 'ArrowDown' ? 1 : -1) + options.length) % options.length)
    } else if (open && e.key === 'Enter') {
      // Takes the category; a second Enter saves the operation. Ctrl+Enter does both.
      e.preventDefault()
      if (options.length) pick(options[active])
    } else if (open && e.key === 'Escape') {
      // Closes the list, not the dialog.
      e.preventDefault()
      e.stopPropagation()
      close()
    }
  }
  return (
    <div className="combo">
      <input ref={input} role="combobox" aria-label={label} aria-expanded={open} aria-controls={`${id}-list`} aria-autocomplete="list"
        aria-activedescendant={open && options.length ? `${id}-${active}` : undefined} autoComplete="off" spellCheck={false}
        placeholder={t('cat.searchPlaceholder')} value={query ?? categoryName(chosen)}
        onChange={(e) => { setQuery(e.target.value); setActive(0); setOpen(true) }}
        onFocus={(e) => e.target.select()} onClick={() => { if (!open) show() }} onKeyDown={onKeyDown}
        // Leaving by Tab or with the mouse keeps what was found, or the previous category when nothing matches.
        onBlur={() => { if (open && options.length) pick(options[active]); else close() }} />
      {open && (
        <ul ref={panel} id={`${id}-list`} role="listbox" aria-label={label} className="combo-panel">
          {options.length === 0 && <li className="combo-empty">{t('cat.noMatch')}</li>}
          {options.map((c, i) => (
            <li key={c?.categoryId ?? 0} id={`${id}-${i}`} role="option" aria-selected={i === active}
              className={!searching && c?.parentId != null ? 'sub' : undefined}
              onMouseDown={(e) => e.preventDefault()} onClick={() => pick(c)}>
              <span>{c ? (searching ? categoryName(c) : c.name) : t('cat.none')}</span>
              {c && (searching || c.parentId == null) && <span className="kind">{t(`cat.${c.kind}`)}</span>}
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
