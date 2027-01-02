import { useRef, useState, type RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Asset, AssetType, ScenarioRates } from '../api/types'
import { ProjectionSettings } from '../components/ProjectionSettings'
import { TaxRateField } from '../components/TaxRate'
import { Confirm, ErrorBox, Field, FormActions, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { today } from '../lib/format'
import { Button, IconButton } from '../components/Button'

/** Dated rate that applies today, if any. */
function rateToday(t: AssetType) {
  const d = today()
  return t.rates.filter((r) => r.effectiveDate <= d && (!r.endDate || r.endDate >= d)).sort((a, b) => b.effectiveDate.localeCompare(a.effectiveDate))[0]
}

/** Name, class and the assets (supports) that follow the type; Save also saves the assumptions shown below it (`assumptions`). */
function TypeForm({ type, assumptions, onDone }: { type?: AssetType; assumptions?: RefObject<(() => Promise<unknown>) | null>; onDone?: (t: AssetType) => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const assets = useGet<Asset[]>('/assets')
  const types = useGet<AssetType[]>('/asset-types')
  const [f, setF] = useState({ name: type?.name ?? '', assetClassId: type?.assetClassId ?? app.lists.ASSET_CLASS?.[0]?.listValueId ?? 0, assetIds: type?.assets.map((a) => a.assetId) ?? [], socialChargesRate: type?.socialChargesRate ?? null })
  const save = useWrite(async () => {
    if (!type) return api<AssetType>('POST', '/asset-types', f)
    const saveAssumptions = assumptions?.current
    const saved = await api<AssetType>('PUT', `/asset-types/${type.assetTypeId}`, f)
    await saveAssumptions?.()
    return saved
  }, onDone)
  const typeName = (id: number | null) => types.data?.find((x) => x.assetTypeId === id)?.name
  const candidates = (assets.data ?? []).filter((a) => a.assetClassId === f.assetClassId || f.assetIds.includes(a.assetId))
  const canEdit = app.permissions?.role !== 'READER'
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      <div className="row">
        <Field label={t('assetTypes.name')}><input required value={f.name} disabled={!canEdit} placeholder={t('assetTypes.namePlaceholder')} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
        <Field label={t('assets.class')}>
          <select value={f.assetClassId} disabled={!canEdit} onChange={(e) => setF({ ...f, assetClassId: Number(e.target.value) })}>
            {(app.lists.ASSET_CLASS ?? []).map((c) => <option key={c.listValueId} value={c.listValueId}>{app.label(c)}</option>)}
          </select>
        </Field>
      </div>
      {(!type || type.kind === 'RATE') && (
        <TaxRateField value={f.socialChargesRate} disabled={!canEdit} onChange={(socialChargesRate) => setF({ ...f, socialChargesRate })} />
      )}
      <fieldset className="scenario-row">
        <legend>{t('assetTypes.assets')}</legend>
        {candidates.length === 0 && <p className="small muted" style={{ margin: 0 }}>{t('assetTypes.noCandidates')}</p>}
        <div className="type-assets">
          {candidates.map((a) => {
            const other = a.assetTypeId != null && a.assetTypeId !== type?.assetTypeId ? typeName(a.assetTypeId) : null
            return (
              <label key={a.assetId} className="check">
                <input type="checkbox" disabled={!canEdit} checked={f.assetIds.includes(a.assetId)}
                  onChange={(e) => setF({ ...f, assetIds: e.target.checked ? [...f.assetIds, a.assetId] : f.assetIds.filter((x) => x !== a.assetId) })} />
                <span>{a.name} <span className="muted small">{a.code}{other ? ` · ${t('assetTypes.nowIn', { name: other })}` : ''}</span></span>
              </label>
            )
          })}
        </div>
        <p className="small muted" style={{ margin: '6px 0 0' }}>{t('assetTypes.assetsHint')}</p>
      </fieldset>
      {canEdit && <FormActions busy={save.isPending} saved={save.isSuccess} />}
    </form>
  )
}

/**
 * Asset types (Livret A, LDD, ETF World…): projection assumptions entered once and followed by every
 * asset of the type, in every account; an asset can still override a value on its own page.
 * Shown as a tab of Lists.
 */
export default function AssetTypes() {
  const app = useApp()
  const { t } = useTranslation()
  const [params, setParams] = useSearchParams()
  const [creating, setCreating] = useState(false)
  const assumptions = useRef<(() => Promise<unknown>) | null>(null)
  const [deleting, setDeleting] = useState<AssetType | null>(null)
  const q = useGet<AssetType[]>('/asset-types')
  const del = useWrite((id: number) => api('DELETE', `/asset-types/${id}`), () => setDeleting(null))
  const openId = Number(params.get('open')) || null
  const open = q.data?.find((x) => x.assetTypeId === openId)
  const setOpen = (id: number | null) => setParams(id ? { open: String(id) } : {}, { replace: true })
  const canEdit = app.permissions?.role !== 'READER'
  const central = (r: ScenarioRates) => r.central
  return (
    <>
      <div className="page-head sub">
        <div>
          <h2>{t('assetTypes.title')}</h2>
          <p className="subtitle">{t('assetTypes.intro')}</p>
        </div>
        <div className="toolbar">
          {canEdit && <Button icon="plus" primary onClick={() => setCreating(true)}>{t('assetTypes.new')}</Button>}
        </div>
      </div>
      <ErrorBox error={q.error ?? del.error} />
      {!q.data ? <Loading /> : q.data.length === 0 ? <div className="card empty">{t('assetTypes.empty')}</div> : (
        <section className="card flush">
          <table className="data num">
            <thead><tr><th>{t('assetTypes.name')}</th><th className="left">{t('assets.class')}</th><th>{t('projection.assumption')}</th><th className="left">{t('assetTypes.assets')}</th><th /></tr></thead>
            <tbody>
              {q.data.map((x) => {
                const now = rateToday(x)
                const g = central(x.growth), y = central(x.yield)
                return (
                  <tr key={x.assetTypeId} className="clickable" onClick={() => setOpen(x.assetTypeId)}>
                    <td className="name"><Link to={`/lists/asset-types?open=${x.assetTypeId}`} onClick={(e) => e.stopPropagation()}>{x.name}</Link>
                      <span className="sub">{t(x.kind === 'MARKET' ? 'projection.kindMarket' : 'projection.kindRate')}</span></td>
                    <td className="left">{app.label(x.assetClassId)}</td>
                    <td>
                      {x.kind === 'RATE'
                        ? (now ? `${app.fmt.pct(now.annualRate, false)} ${t('projection.today').toLowerCase()}` : g != null ? app.fmt.pct(g, false) : <span className="muted">{t('projection.defaults')}</span>)
                        : (g != null ? app.fmt.pct(g, true) : <span className="muted">{t('projection.defaults')}</span>)}
                      {y != null && Number(y) > 0 && <span className="sub">{t('projection.yieldShort', { rate: app.fmt.pct(y, false) })}</span>}
                      {x.kind === 'RATE' && x.socialChargesRate != null && <span className="sub">{t('tax.short', { rate: app.fmt.number(Number(x.socialChargesRate) * 100, 1) + ' %' })}</span>}
                      {x.rates.length > 0 && <span className="sub">{t('assetTypes.ratesCount', { count: x.rates.length })}</span>}
                    </td>
                    <td className="left">{x.assets.length ? x.assets.map((a) => a.name).join(' · ') : <span className="muted">—</span>}</td>
                    <td>{canEdit && <IconButton icon="trash" label={t('app.delete')} danger onClick={(e) => { e.stopPropagation(); setDeleting(x) }} />}</td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </section>
      )}
      <Modal title={t('assetTypes.new')} open={creating} onClose={() => setCreating(false)} wide>
        {creating && <TypeForm onDone={(x) => { setCreating(false); setOpen(x.assetTypeId) }} />}
      </Modal>
      <Modal title={open?.name ?? ''} open={!!open} onClose={() => setOpen(null)} wide>
        {open && (
          <div className="form">
            <TypeForm key={open.assetTypeId} type={open} assumptions={assumptions} />
            <h3 className="section-title" style={{ marginTop: 8 }}>{t('projection.settings')}</h3>
            <ProjectionSettings key={`p-${open.assetTypeId}`} assetTypeId={open.assetTypeId} classCode={open.assetClassCode} embedded saveRef={assumptions} />
          </div>
        )}
      </Modal>
      {deleting && <Confirm text={t('assetTypes.confirmDelete', { name: deleting.name, count: deleting.assets.length })} onClose={() => setDeleting(null)} onConfirm={() => del.mutate(deleting.assetTypeId)} />}
    </>
  )
}
