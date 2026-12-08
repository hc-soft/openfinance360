import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { CustomDashboard, GlobalDashboard, Widget } from '../api/types'
import { PeriodBar } from '../components/Layout'
import { Confirm, ErrorBox, Field, Loading, Modal } from '../components/Ui'
import { WIDGETS } from '../components/Widgets'
import { scopeQuery, useApp } from '../lib/app'

export default function Custom() {
  const app = useApp()
  const { t } = useTranslation()
  const list = useGet<CustomDashboard[]>('/dashboard/custom')
  const [selected, setSelected] = useState<number | null>(null)
  const [naming, setNaming] = useState<{ id?: number; name: string } | null>(null)
  const [deleting, setDeleting] = useState(false)
  const current = list.data?.find((d) => d.customDashboardId === selected) ?? list.data?.[0]
  const data = useGet<GlobalDashboard>(current ? `/dashboard/global?${scopeQuery(app)}` : null)
  const save = useWrite((d: { id?: number; name: string; layout: Widget[] }) =>
    d.id ? api<CustomDashboard>('PUT', `/dashboard/custom/${d.id}`, { name: d.name, layout: d.layout }) : api<CustomDashboard>('POST', '/dashboard/custom', { name: d.name, layout: d.layout }),
  (r) => setSelected(r.customDashboardId))
  const del = useWrite((id: number) => api('DELETE', `/dashboard/custom/${id}`), () => setSelected(null))
  const layout = current?.layout ?? []
  const setLayout = (l: Widget[]) => current && save.mutate({ id: current.customDashboardId, name: current.name, layout: l })
  const move = (i: number, dir: -1 | 1) => {
    const l = [...layout]
    const j = i + dir
    if (j < 0 || j >= l.length) return
    ;[l[i], l[j]] = [l[j], l[i]]
    setLayout(l)
  }
  return (
    <>
      <header className="page-head">
        <div>
          <h1>{t('custom.title')}</h1>
          <div className="toolbar" style={{ marginTop: 10 }}>
            {list.data?.map((d) => (
              <button key={d.customDashboardId} className={`btn small${current?.customDashboardId === d.customDashboardId ? ' primary' : ''}`} onClick={() => setSelected(d.customDashboardId)}>{d.name}</button>
            ))}
            <button className="btn small" onClick={() => setNaming({ name: '' })}>+ {t('custom.new')}</button>
          </div>
        </div>
        {current && <PeriodBar />}
      </header>
      <ErrorBox error={list.error ?? save.error} />
      {current && (
        <div className="toolbar">
          <select aria-label={t('custom.addWidget')} className="btn" value="" onChange={(e) => e.target.value && setLayout([...layout, { type: e.target.value }])}>
            <option value="">{t('custom.addWidget')}…</option>
            {Object.keys(WIDGETS).map((w) => <option key={w} value={w}>{t(`custom.widget.${w}`)}</option>)}
          </select>
          <button className="btn" onClick={() => setNaming({ id: current.customDashboardId, name: current.name })}>{t('custom.rename')}</button>
          <button className="btn danger" onClick={() => setDeleting(true)}>{t('app.delete')}</button>
        </div>
      )}
      {current && layout.length === 0 && <div className="card empty">{t('custom.empty')}</div>}
      {current && !data.data && layout.length > 0 && <Loading />}
      {data.data && layout.map((w, i) => {
        const W = WIDGETS[w.type]
        if (!W) return null
        return (
          <div key={i} style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            <div className="toolbar" style={{ justifyContent: 'flex-end' }}>
              <button className="btn ghost small" onClick={() => move(i, -1)} aria-label={t('custom.moveUp')}>↑</button>
              <button className="btn ghost small" onClick={() => move(i, 1)} aria-label={t('custom.moveDown')}>↓</button>
              <button className="btn ghost small" onClick={() => setLayout(layout.filter((_, j) => j !== i))}>{t('custom.remove')}</button>
            </div>
            <W d={data.data!} />
          </div>
        )
      })}
      <Modal title={naming?.id ? t('custom.rename') : t('custom.new')} open={naming != null} onClose={() => setNaming(null)}>
        {naming && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate({ id: naming.id, name: naming.name, layout: naming.id ? layout : [{ type: 'keyFigures' }, { type: 'valueChart' }] }); setNaming(null) }}>
            <Field label={t('app.name')}><input required value={naming.name} onChange={(e) => setNaming({ ...naming, name: e.target.value })} /></Field>
            <div className="form-actions"><button type="button" className="btn" onClick={() => setNaming(null)}>{t('app.cancel')}</button><button className="btn primary">{t('app.save')}</button></div>
          </form>
        )}
      </Modal>
      {deleting && current && <Confirm text={t('app.confirmDelete', { name: current.name })} onClose={() => setDeleting(false)} onConfirm={() => del.mutate(current.customDashboardId)} />}
    </>
  )
}
