import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Asset, AssetPrice, PriceChange } from '../api/types'
import { AssetForm } from '../components/Forms'
import { PeriodBar, usePeriodLabel } from '../components/Layout'
import { ErrorBox, Field, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { periodStart, tone } from '../lib/format'
import { Button } from '../components/Button'

export default function Assets() {
  const app = useApp()
  const { t } = useTranslation()
  const nav = useNavigate()
  const [creating, setCreating] = useState(false)
  const [search, setSearch] = useState('')
  const q = useGet<Asset[]>('/assets')
  const periodLabel = usePeriodLabel()
  // Same display period as the dashboard and the asset page.
  const from = periodStart(app.period, app.customFrom)
  const changes = useGet<PriceChange[]>(`/assets/price-changes${from ? `?from=${from}` : ''}`)
  const changeOf = new Map((changes.data ?? []).map((c) => [c.assetId, c]))
  const run = useWrite(() => api<{ updated: number; failed: string[] }>('POST', '/admin/prices/run'))
  const rows = (q.data ?? []).filter((a) => !search || `${a.name} ${a.code} ${a.isin ?? ''} ${a.priceKey ?? ''}`.toLowerCase().includes(search.toLowerCase()))
  return (
    <>
      <header className="page-head">
        <h1>{t('assets.title')}</h1>
        <PeriodBar>
          <input type="search" aria-label={t('app.search')} placeholder={t('app.search')} value={search} onChange={(e) => setSearch(e.target.value)}
            style={{ width: 160, minHeight: 38, border: '1px solid var(--line)', borderRadius: 8, padding: '0 10px', background: 'var(--surface)' }} />
          {app.permissions?.role === 'ADMIN' && <Button icon="refresh" disabled={run.isPending} onClick={() => run.mutate(undefined)}>{t('assets.runPrices')}</Button>}
          {app.permissions?.role !== 'READER' && <Button icon="plus" primary onClick={() => setCreating(true)}>{t('assets.new')}</Button>}
        </PeriodBar>
      </header>
      <ErrorBox error={q.error ?? changes.error ?? run.error} />
      {run.data && <div className="alert" role="status">{run.data.updated} ✓{run.data.failed.length ? ` · ${t('assets.fetchFailed')}: ${run.data.failed.join(', ')}` : ''}</div>}
      {!q.data ? <Loading /> : (
        <section className="card flush">
          <div className="table-scroll">
            <table className="data num">
              <thead><tr><th>{t('assets.name')}</th><th className="left">{t('assets.class')}</th><th className="left">{t('assetTypes.type')}</th><th className="left">{t('assets.categories')}</th><th className="left">{t('assets.priceSource')}</th><th>{t('assets.lastPrice')}</th><th>{t('assets.priceChange')}<span className="sub">{periodLabel}</span></th><th>{t('accounts.positions')}</th></tr></thead>
              <tbody>
                {rows.map((a) => (
                  <tr key={a.assetId} className="clickable" onClick={() => nav(`/assets/${a.assetId}`)}>
                    <td className="name"><Link to={`/assets/${a.assetId}`}>{a.name}</Link><span className="sub">{[a.code, a.isin].filter(Boolean).join(' · ')}</span></td>
                    <td className="left">{app.label(a.assetClassId)}<span className="sub">{t(`assets.${a.valuationMode}`)}</span></td>
                    <td className="left">{a.assetTypeId ? <Link to={`/lists/asset-types?open=${a.assetTypeId}`} onClick={(e) => e.stopPropagation()}>{a.assetTypeName}</Link> : <span className="muted">—</span>}</td>
                    <td className="left">{a.categoryTagIds?.length ? a.categoryTagIds.map((id) => app.label(id)).join(' · ') : <span className="muted">—</span>}</td>
                    <td className="left">{t(`assets.${a.priceSource}`, { defaultValue: a.priceSource })}<span className="sub">{a.priceKey}</span></td>
                    <td>{a.lastPrice != null ? `${app.fmt.price(a.lastPrice)} ${a.currency}` : '—'}<span className={`sub${a.lastFetchFailed ? ' loss' : ''}`}>{a.lastFetchFailed ? t('assets.fetchFailed') : app.fmt.date(a.lastPriceDate, 'short')}</span></td>
                    <PriceChangeCell change={changeOf.get(a.assetId)} />
                    <td className="muted">{a.positionCount}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}
      <PriceHistory />
      <Modal title={t('assets.new')} open={creating} onClose={() => setCreating(false)} wide><AssetForm onDone={() => setCreating(false)} /></Modal>
    </>
  )
}

/** Price change over the display period, with the price it starts from. */
function PriceChangeCell({ change: c }: { change?: PriceChange }) {
  const app = useApp()
  if (c?.change == null) return <td className="muted">—</td>
  return <td className={tone(c.change)}>{app.fmt.pct(c.change)}<span className="sub">{app.fmt.price(c.startPrice)} · {app.fmt.date(c.startDate, 'short')}</span></td>
}

/** All prices with filters (asset, ISIN, key, source, dates). */
function PriceHistory() {
  const app = useApp()
  const { t } = useTranslation()
  const [f, setF] = useState({ isin: '', priceKey: '', source: '', from: '', to: '' })
  const qs = new URLSearchParams(Object.entries(f).filter(([, v]) => v)).toString()
  const q = useGet<AssetPrice[]>(`/prices?limit=300&${qs}`)
  return (
    <section className="card flush">
      <div className="card-head"><h2>{t('assets.prices')}</h2></div>
      <div className="row" style={{ padding: '0 20px 12px' }}>
        <Field label={t('assets.isin')}><input value={f.isin} onChange={(e) => setF({ ...f, isin: e.target.value })} /></Field>
        <Field label={t('assets.priceKey')}><input value={f.priceKey} onChange={(e) => setF({ ...f, priceKey: e.target.value })} /></Field>
        <Field label={t('assets.priceSource')}>
          <select value={f.source} onChange={(e) => setF({ ...f, source: e.target.value })}><option value="">{t('app.all')}</option><option value="MANUAL">{t('assets.MANUAL')}</option><option value="YAHOO">{t('assets.YAHOO')}</option></select>
        </Field>
        <Field label={t('app.from')}><input type="date" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} /></Field>
        <Field label={t('app.to')}><input type="date" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} /></Field>
      </div>
      <div className="table-scroll">
        <table className="data num">
          <thead><tr><th>{t('app.date')}</th><th className="left">{t('assets.code')}</th><th>{t('assets.price')}</th><th className="left">{t('assets.priceSource')}</th><th className="left">{t('app.comment')}</th></tr></thead>
          <tbody>
            {(q.data ?? []).map((p) => (
              <tr key={p.assetPriceId}>
                <td>{app.fmt.date(p.priceDate, 'short')}</td><td className="left">{p.assetCode}</td><td>{app.fmt.price(p.price)}</td>
                <td className="left muted">{t(`assets.${p.source}`, { defaultValue: p.source })}</td><td className="left muted">{p.comment}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
}
