import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { CustomDashboard, Widget } from '../api/types'
import { Button, IconButton } from './Button'
import { Icon } from './Icons'
import { Confirm, ErrorBox, Field, FormActions, Modal } from './Ui'
import { WIDGETS } from './Widgets'

const STORAGE_KEY = 'of360.dashboard'
const NEW_LAYOUT: Widget[] = [{ type: 'keyFigures' }, { type: 'valueChart' }]

/** The user's own dashboards and the one shown (null: the default dashboard), remembered in the browser. */
export function useDashboardChoice() {
  const list = useGet<CustomDashboard[]>('/dashboard/custom')
  const [selected, setSelected] = useState<number | null>(() => Number(localStorage.getItem(STORAGE_KEY)) || null)
  const select = (id: number | null) => {
    setSelected(id)
    if (id == null) localStorage.removeItem(STORAGE_KEY)
    else localStorage.setItem(STORAGE_KEY, String(id))
  }
  const current = list.data?.find((b) => b.customDashboardId === selected) ?? null
  return {
    dashboards: list.data ?? [],
    current,
    select,
    error: list.error,
    /** The chosen dashboard is not in the list yet: first load, or just created. */
    pending: selected != null && !current && list.isFetching,
  }
}

/** Dropdown of the dashboards (default one first) and the "Manage" button. */
export function DashboardPicker({ dashboards, current, onSelect, children }: {
  dashboards: CustomDashboard[]; current: CustomDashboard | null; onSelect: (id: number | null) => void
  /** More buttons, after "Manage". */ children?: ReactNode
}) {
  const { t } = useTranslation()
  const [managing, setManaging] = useState(false)
  return (
    <div className="toolbar dash-pick">
      <span className="btn select-btn">
        <Icon.custom />
        <select aria-label={t('custom.shown')} value={current?.customDashboardId ?? ''} onChange={(e) => onSelect(Number(e.target.value) || null)}>
          <option value="">{t('custom.default')}</option>
          {dashboards.map((b) => <option key={b.customDashboardId} value={b.customDashboardId}>{b.name}</option>)}
        </select>
      </span>
      <Button icon="settings" title={t('custom.title')} aria-label={`${t('custom.manage')} · ${t('custom.title')}`} onClick={() => setManaging(true)}>{t('custom.manage')}</Button>
      {children}
      {managing && <ManageDashboards dashboards={dashboards} current={current} onSelect={onSelect} onClose={() => setManaging(false)} />}
    </div>
  )
}

interface Draft { id?: number; name: string; layout: Widget[]; sortOrder: number }

/** Add, edit (name and widgets) and delete the user's dashboards. A dashboard just saved is the one shown. */
function ManageDashboards({ dashboards, current, onSelect, onClose }: {
  dashboards: CustomDashboard[]; current: CustomDashboard | null; onSelect: (id: number | null) => void; onClose: () => void
}) {
  const { t } = useTranslation()
  const [draft, setDraft] = useState<Draft | null>(null)
  const [deleting, setDeleting] = useState<CustomDashboard | null>(null)
  const del = useWrite((b: CustomDashboard) => api('DELETE', `/dashboard/custom/${b.customDashboardId}`).then(() => b),
    (b) => { if (b.customDashboardId === current?.customDashboardId) onSelect(null) })
  if (draft) {
    return <DashboardForm initial={draft} onClose={() => setDraft(null)} onSaved={(b) => { onSelect(b.customDashboardId); onClose() }} />
  }
  return (
    <>
      <Modal title={t('custom.title')} open onClose={onClose}>
        <ErrorBox error={del.error} />
        {dashboards.length === 0 ? <p className="muted">{t('custom.none')}</p> : (
          <ul className="dash-items">
            {dashboards.map((b) => (
              <li key={b.customDashboardId}>
                <span className="name">{b.name}</span>
                <IconButton icon="edit" label={`${t('app.edit')} · ${b.name}`}
                  onClick={() => setDraft({ id: b.customDashboardId, name: b.name, layout: b.layout, sortOrder: b.sortOrder })} />
                <IconButton icon="trash" danger label={`${t('app.delete')} · ${b.name}`} onClick={() => setDeleting(b)} />
              </li>
            ))}
          </ul>
        )}
        <Button icon="plus" onClick={() => setDraft({ name: '', layout: NEW_LAYOUT, sortOrder: 0 })}>{t('custom.new')}</Button>
      </Modal>
      {deleting && <Confirm text={t('app.confirmDelete', { name: deleting.name })} onClose={() => setDeleting(null)} onConfirm={() => del.mutate(deleting)} />}
    </>
  )
}

function DashboardForm({ initial, onClose, onSaved }: { initial: Draft; onClose: () => void; onSaved: (b: CustomDashboard) => void }) {
  const { t } = useTranslation()
  const [d, setD] = useState(initial)
  const save = useWrite(({ id, ...body }: Draft) =>
    id ? api<CustomDashboard>('PUT', `/dashboard/custom/${id}`, body) : api<CustomDashboard>('POST', '/dashboard/custom', body), onSaved)
  const setLayout = (layout: Widget[]) => setD({ ...d, layout })
  const move = (i: number, dir: -1 | 1) => {
    const l = [...d.layout]
    ;[l[i], l[i + dir]] = [l[i + dir], l[i]]
    setLayout(l)
  }
  return (
    <Modal title={initial.id ? t('custom.edit') : t('custom.new')} open onClose={onClose}>
      <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(d) }}>
        <ErrorBox error={save.error} />
        <Field label={t('app.name')}><input required data-autofocus value={d.name} onChange={(e) => setD({ ...d, name: e.target.value })} /></Field>
        <div className="field">
          {t('custom.widgets')}
          {d.layout.length === 0 ? <p className="muted">{t('custom.empty')}</p> : (
            <ol className="dash-items">
              {d.layout.map((w, i) => {
                const name = w.type in WIDGETS ? t(`custom.widget.${w.type}`) : w.type
                return (
                  <li key={i}>
                    <span className="name">{name}</span>
                    <IconButton icon="arrowUp" label={`${t('custom.moveUp')} · ${name}`} disabled={i === 0} onClick={() => move(i, -1)} />
                    <IconButton icon="arrowDown" label={`${t('custom.moveDown')} · ${name}`} disabled={i === d.layout.length - 1} onClick={() => move(i, 1)} />
                    <IconButton icon="trash" danger label={`${t('custom.remove')} · ${name}`} onClick={() => setLayout(d.layout.filter((_, j) => j !== i))} />
                  </li>
                )
              })}
            </ol>
          )}
        </div>
        <span className="btn select-btn" style={{ alignSelf: 'flex-start' }}>
          <Icon.plus />
          <select aria-label={t('custom.addWidget')} value="" onChange={(e) => e.target.value && setLayout([...d.layout, { type: e.target.value }])}>
            <option value="">{t('custom.addWidget')}…</option>
            {Object.keys(WIDGETS).map((w) => <option key={w} value={w}>{t(`custom.widget.${w}`)}</option>)}
          </select>
        </span>
        <FormActions busy={save.isPending} />
      </form>
    </Modal>
  )
}
