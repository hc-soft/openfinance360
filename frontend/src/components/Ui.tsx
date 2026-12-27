import { createContext, useContext, useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode, type RefObject } from 'react'
import { createPortal } from 'react-dom'
import { useTranslation } from 'react-i18next'
import { ApiError } from '../api/client'
import type { Dec } from '../api/types'
import { useApp } from '../lib/app'
import { tone } from '../lib/format'
import { Icon } from './Icons'
import { Button, type IconName } from './Button'

export function Money({ v, currency, signed = false }: { v: Dec | null | undefined; currency?: string; signed?: boolean }) {
  const { fmt } = useApp()
  return <span className={signed ? `num ${tone(v)}` : 'num'}>{signed ? fmt.signedMoney(v, currency) : fmt.money(v, currency)}</span>
}

export function Pct({ v }: { v: Dec | null | undefined }) {
  const { fmt } = useApp()
  return <span className={`num ${tone(v)}`}>{fmt.pct(v)}</span>
}

/** The open dialog around a form: where its header shows the form's buttons (null until mounted), and how to close it. */
const ModalContext = createContext<{ slot: HTMLElement | null; close: () => void } | null>(null)

export function Modal({ title, open, onClose, children, wide, className, actions, dialogRef }: {
  title: string; open: boolean; onClose: () => void; children: ReactNode; wide?: boolean
  /** Extra class on the dialog (e.g. `chart-full`). */ className?: string
  /** Buttons shown in the header, before the close button. */ actions?: ReactNode
  dialogRef?: RefObject<HTMLDialogElement | null>
}) {
  const ownRef = useRef<HTMLDialogElement>(null)
  const ref = dialogRef ?? ownRef
  const [slot, setSlot] = useState<HTMLElement | null>(null)
  const { t } = useTranslation()
  useEffect(() => {
    const d = ref.current
    if (!d) return
    if (open && !d.open) {
      if (typeof d.showModal === 'function') {
        try { d.showModal() } catch { d.setAttribute('open', '') }
      } else d.setAttribute('open', '')
      // Start in the form's first useful field rather than on the close button; not on a touch screen, where it would open the keyboard.
      if (!window.matchMedia?.('(pointer: coarse)').matches) {
        const first = d.querySelector<HTMLElement>('[data-autofocus]')
        first?.focus()
        if (first instanceof HTMLInputElement) first.select()
      }
    }
  }, [open])
  if (!open) return null
  return (
    <dialog ref={ref} className={`modal${wide ? ' wide' : ''}${className ? ` ${className}` : ''}`} onClose={onClose} onCancel={onClose} aria-label={title}>
      <div className="modal-head">
        <h2>{title}</h2>
        <div className="modal-form-actions" ref={setSlot} />
        <div className="modal-actions">
          {actions}
          <button className="icon-btn" onClick={onClose} aria-label={t('app.close')}><Icon.close /></button>
        </div>
      </div>
      <div className="modal-body"><ModalContext value={{ slot, close: onClose }}>{children}</ModalContext></div>
    </dialog>
  )
}

/**
 * Cancel and Save of a dialog's form, shown in the dialog's header so they stay visible while the form scrolls.
 * Placed inside the form, it submits it (validation and Enter key included); with `onSave` it runs that instead.
 */
export function FormActions({ label, icon = 'check', busy, disabled, saved, onSave }: {
  /** Text of the main button, "Save" by default. */ label?: string
  /** Its icon, a check mark by default. */ icon?: IconName
  busy?: boolean
  disabled?: boolean
  /** For a dialog that stays open once saved: says "Saved" until something is changed again. */ saved?: boolean
  onSave?: () => void
}) {
  const modal = useContext(ModalContext)
  const { t } = useTranslation()
  const marker = useRef<HTMLSpanElement>(null)
  const ownId = useId()
  const [formId, setFormId] = useState<string>()
  const [changed, setChanged] = useState(false)
  // The header is outside the form: its button is tied to the form by id.
  useLayoutEffect(() => {
    const form = marker.current?.closest('form')
    if (!form) return
    if (!form.id) form.id = ownId
    setFormId(form.id)
  }, [ownId])
  useEffect(() => {
    if (!saved) return
    setChanged(false)
    const root = marker.current?.closest('dialog')
    const onInput = () => setChanged(true)
    root?.addEventListener('input', onInput)
    return () => root?.removeEventListener('input', onInput)
  }, [saved])
  const buttons = (
    <>
      {saved && !changed && <span className="small muted" role="status">{t('app.saved')}</span>}
      {modal && <Button icon="close" type="button" onClick={modal.close}>{t('app.cancel')}</Button>}
      <Button icon={icon} primary type={onSave ? 'button' : 'submit'} form={onSave ? undefined : formId} disabled={busy || disabled} onClick={onSave}>{label ?? t('app.save')}</Button>
    </>
  )
  return (
    <>
      <span ref={marker} hidden />
      {!modal ? <div className="form-actions">{buttons}</div> : modal.slot && createPortal(buttons, modal.slot)}
    </>
  )
}

export function Field({ label, children, hint, error }: { label: string; children: ReactNode; hint?: string; error?: string }) {
  return (
    <label className="field">
      {label}
      {children}
      {hint && <span className="hint">{hint}</span>}
      {error && <span className="error">{error}</span>}
    </label>
  )
}

export function ErrorBox({ error }: { error: unknown }) {
  const { t } = useTranslation()
  const inModal = useContext(ModalContext) != null
  const ref = useRef<HTMLDivElement>(null)
  // Save sits in the dialog's header: bring the message into view when the form is scrolled down.
  useEffect(() => { if (error && inModal) ref.current?.scrollIntoView?.({ block: 'nearest' }) }, [error, inModal])
  if (!error) return null
  const msg = error instanceof ApiError ? t(`apiError.${error.code ?? `http_${error.status}`}`, { defaultValue: error.message }) : t('app.error')
  return <div ref={ref} className="alert warn" role="alert">{msg}</div>
}

export function Loading() {
  const { t } = useTranslation()
  return <div className="empty" aria-busy="true">{t('app.loading')}</div>
}

export function Tabs<T extends string>({ tabs, value, onChange, label }: { tabs: { id: T; label: string }[]; value: T; onChange: (v: T) => void; label: string }) {
  const ref = useRef<HTMLDivElement>(null)
  // The row scrolls sideways on a phone: keep the chosen tab in view.
  useEffect(() => { ref.current?.querySelector('[aria-selected="true"]')?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' }) }, [value])
  return (
    <div role="tablist" aria-label={label} className="tabs" ref={ref}>
      {tabs.map((tb) => (
        <button key={tb.id} role="tab" aria-selected={value === tb.id} onClick={() => onChange(tb.id)}>{tb.label}</button>
      ))}
    </div>
  )
}

export function InOut({ sign, onChange }: { sign: 1 | -1; onChange: (s: 1 | -1) => void }) {
  const { t } = useTranslation()
  return (
    <div className="field">
      {t('ops.direction')}
      <div role="group" aria-label={t('ops.direction')} className="segmented inout">
        <button type="button" className="in" aria-pressed={sign === 1} onClick={() => onChange(1)}><Icon.arrowUp />{t('ops.in')}</button>
        <button type="button" className="out" aria-pressed={sign === -1} onClick={() => onChange(-1)}><Icon.arrowDown />{t('ops.out')}</button>
      </div>
    </div>
  )
}

/** Checkbox that also shows a mixed state (some but not all of its items chosen). */
function TriCheck({ checked, mixed, onChange, children }: { checked: boolean; mixed: boolean; onChange: (on: boolean) => void; children: ReactNode }) {
  const ref = useRef<HTMLInputElement>(null)
  useEffect(() => { if (ref.current) ref.current.indeterminate = mixed }, [mixed])
  return (
    <label className="check group-check">
      <input ref={ref} type="checkbox" checked={checked} aria-checked={mixed ? 'mixed' : checked} onChange={(e) => onChange(e.target.checked)} />
      {children}
    </label>
  )
}

/**
 * Multi-select dropdown with checkboxes and optional groups. "Select all" and "Deselect all" act on every option;
 * each group header is a checkbox that selects or deselects the whole group.
 */
export function MultiSelect({ label, options, value, onChange }: {
  label: string
  options: { id: number; label: string; group?: string }[]
  value: number[]
  onChange: (v: number[]) => void
}) {
  const [open, setOpen] = useState(false)
  const ref = useRef<HTMLDivElement>(null)
  const { t } = useTranslation()
  useEffect(() => {
    const h = (e: MouseEvent) => { if (ref.current && !ref.current.contains(e.target as Node)) setOpen(false) }
    document.addEventListener('mousedown', h)
    return () => document.removeEventListener('mousedown', h)
  }, [])
  const chosen = new Set(value)
  const allChosen = options.length > 0 && options.every((o) => chosen.has(o.id))
  const setGroup = (ids: number[], on: boolean) => {
    const rest = value.filter((x) => !ids.includes(x))
    onChange(on ? [...rest, ...ids] : rest)
  }
  const groupIds = (g: string) => options.filter((o) => o.group === g).map((o) => o.id)
  let lastGroup: string | undefined
  return (
    <div className="dropdown" ref={ref}>
      <Button icon="filter" aria-expanded={open} onClick={() => setOpen(!open)}>{label} <Icon.chevron /></Button>
      {open && (
        <div className="dropdown-panel" role="group" aria-label={label}>
          <div className="panel-bulk">
            <Button icon="checkAll" ghost small type="button" disabled={allChosen} onClick={() => onChange(options.map((o) => o.id))}>{t('filter.selectAll')}</Button>
            <Button icon="uncheckAll" ghost small type="button" disabled={value.length === 0} onClick={() => onChange([])}>{t('filter.deselectAll')}</Button>
          </div>
          {options.map((o) => {
            let header: ReactNode = null
            if (o.group && o.group !== lastGroup) {
              const ids = groupIds(o.group)
              const n = ids.filter((id) => chosen.has(id)).length
              header = (
                <TriCheck checked={n === ids.length} mixed={n > 0 && n < ids.length} onChange={(on) => setGroup(ids, on)}>
                  {o.group}
                </TriCheck>
              )
            }
            lastGroup = o.group
            return (
              <div key={o.id}>
                {header}
                <label className={o.group ? 'check in-group' : 'check'}>
                  <input type="checkbox" checked={chosen.has(o.id)} onChange={(e) => onChange(e.target.checked ? [...value, o.id] : value.filter((x) => x !== o.id))} />
                  {o.label}
                </label>
              </div>
            )
          })}
        </div>
      )}
    </div>
  )
}

/** Hidden columns of a table, kept in the browser (localStorage) under `key`. New columns show by default. */
export function useHiddenColumns(key: string, defaults: string[]): [string[], (v: string[]) => void] {
  const [hidden, setHidden] = useState<string[]>(() => {
    try {
      const saved = JSON.parse(localStorage.getItem(key) ?? 'null')
      return Array.isArray(saved) ? saved.filter((x): x is string => typeof x === 'string') : defaults
    } catch {
      return defaults
    }
  })
  const set = (v: string[]) => { localStorage.setItem(key, JSON.stringify(v)); setHidden(v) }
  return [hidden, set]
}

/** "Columns" dropdown: one checkbox per column, at least one stays shown; a reset restores the default columns. */
export function ColumnPicker({ columns, hidden, onChange, onReset }: {
  columns: { key: string; label: string }[]
  hidden: string[]
  onChange: (hidden: string[]) => void
  onReset: () => void
}) {
  const [open, setOpen] = useState(false)
  const ref = useRef<HTMLDivElement>(null)
  const { t } = useTranslation()
  useEffect(() => {
    const h = (e: MouseEvent) => { if (ref.current && !ref.current.contains(e.target as Node)) setOpen(false) }
    document.addEventListener('mousedown', h)
    return () => document.removeEventListener('mousedown', h)
  }, [])
  const shown = columns.filter((c) => !hidden.includes(c.key)).length
  const label = t('table.columns', { shown, total: columns.length })
  return (
    <div className="dropdown" ref={ref}>
      <Button icon="columns" small type="button" aria-expanded={open} onClick={() => setOpen(!open)}>{label} <Icon.chevron /></Button>
      {open && (
        <div className="dropdown-panel" role="group" aria-label={t('table.columnsTitle')}>
          {columns.map((c) => {
            const visible = !hidden.includes(c.key)
            return (
              <label key={c.key} className="check">
                <input type="checkbox" checked={visible} disabled={visible && shown === 1}
                  onChange={() => onChange(visible ? [...hidden, c.key] : hidden.filter((x) => x !== c.key))} />
                {c.label}
              </label>
            )
          })}
          <div className="panel-actions">
            <Button icon="checkAll" ghost small type="button" disabled={shown === columns.length} onClick={() => onChange([])}>{t('table.allColumns')}</Button>
            <Button icon="reset" ghost small type="button" onClick={onReset}>{t('table.defaultColumns')}</Button>
          </div>
        </div>
      )}
    </div>
  )
}

export function Confirm({ text, onConfirm, onClose }: { text: string; onConfirm: () => void; onClose: () => void }) {
  const { t } = useTranslation()
  return (
    <Modal title={t('app.delete')} open onClose={onClose}>
      <p>{text}</p>
      <div className="form-actions">
        <Button icon="close" onClick={onClose}>{t('app.cancel')}</Button>
        <Button icon="trash" primary onClick={() => { onConfirm(); onClose() }}>{t('app.delete')}</Button>
      </div>
    </Modal>
  )
}

/**
 * A card whose body folds away behind its title, closed by default; whether it is open is kept in this browser
 * under [storageKey]. [summary] says in one line what the closed card holds.
 */
export function Collapsible({ id, storageKey, title, summary, defaultOpen = false, children }: {
  id: string; storageKey: string; title: string; summary?: ReactNode; defaultOpen?: boolean; children: ReactNode
}) {
  const [open, setOpenState] = useState<boolean>(() => {
    try { const v = localStorage.getItem(storageKey); return v == null ? defaultOpen : v === 'true' } catch { return defaultOpen }
  })
  const setOpen = (v: boolean) => { setOpenState(v); try { localStorage.setItem(storageKey, String(v)) } catch { /* private mode */ } }
  return (
    <section className={`card collapsible${open ? ' open' : ''}`} aria-labelledby={id}>
      <div className="card-head">
        <h2 id={id}>
          <button type="button" className="collapse-toggle" aria-expanded={open} aria-controls={`${id}-body`} onClick={() => setOpen(!open)}>
            <Icon.chevron />{title}
          </button>
        </h2>
        {summary != null && summary !== '' && <span className="small muted num collapse-summary">{summary}</span>}
      </div>
      <div id={`${id}-body`} hidden={!open}>{children}</div>
    </section>
  )
}

/**
 * Compact bar pinned to the top of the screen once the page title (anchor) has scrolled out of view, so the
 * page's subject stays visible in long lists. It takes no room in the layout and is hidden while the title shows.
 */
export function StickyTitle({ anchor, children }: { anchor: RefObject<HTMLElement | null>; children: ReactNode }) {
  const [shown, setShown] = useState(false)
  useEffect(() => {
    const el = anchor.current
    if (!el || typeof IntersectionObserver === 'undefined') return
    const io = new IntersectionObserver(([e]) => setShown(!e.isIntersecting && e.boundingClientRect.top < 0))
    io.observe(el)
    return () => io.disconnect()
  }, [anchor])
  return (
    <div className="sticky-title" aria-hidden={!shown} inert={!shown} data-shown={shown}>
      <div className={`sticky-title-bar${shown ? ' shown' : ''}`}>{children}</div>
    </div>
  )
}
