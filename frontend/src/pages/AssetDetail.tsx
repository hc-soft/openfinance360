import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Asset, AssetPrice } from '../api/types'
import { ExpandChart, PriceChart, useTrendMode } from '../components/Charts'
import { ChartZoom } from '../components/ChartZoom'
import { AssetForm } from '../components/Forms'
import { Icon } from '../components/Icons'
import { PeriodBar, usePeriodLabel } from '../components/Layout'
import { ProjectionSettings } from '../components/ProjectionSettings'
import { Confirm, ErrorBox, Field, FormActions, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { num, periodStart, pointsSince, today } from '../lib/format'
import { Button, IconButton } from '../components/Button'

export default function AssetDetail() {
  const id = Number(useParams().id)
  const app = useApp()
  const { t } = useTranslation()
  const nav = useNavigate()
  const periodLabel = usePeriodLabel()
  const [editing, setEditing] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [price, setPrice] = useState<{ id?: number; priceDate: string; price: string; subscriptionPrice: string; comment: string } | null>(null)
  const [range, setRange] = useState({ from: `${new Date().getFullYear() - 1}-01-01`, to: today() })
  const a = useGet<Asset>(`/assets/${id}`)
  const prices = useGet<AssetPrice[]>(`/assets/${id}/prices`)
  const save = useWrite(() => {
    const body = { assetId: id, priceDate: price!.priceDate, price: Number(price!.price), subscriptionPrice: price!.subscriptionPrice ? Number(price!.subscriptionPrice) : null, comment: price!.comment || null }
    return price!.id ? api('PUT', `/prices/${price!.id}`, body) : api('POST', '/prices', body)
  }, () => setPrice(null))
  const delPrice = useWrite((pid: number) => api('DELETE', `/prices/${pid}`))
  const backfill = useWrite(() => api<{ prices: number }>('POST', `/assets/${id}/backfill`, range))
  const del = useWrite(() => api('DELETE', `/assets/${id}`), () => nav('/assets'))
  const trend = useTrendMode(a.data?.trendMode)
  if (a.error) return <ErrorBox error={a.error} />
  if (!a.data) return <Loading />
  const asset = a.data
  const canEdit = app.permissions?.role !== 'READER'
  const all = [...(prices.data ?? [])].reverse().map((p) => ({ d: p.priceDate, p: num(p.price) }))
  // Same display period as the dashboard; the last price before it is kept as the starting point.
  const points = pointsSince(all, periodStart(app.period, app.customFrom))
  const shownFrom = points[0]?.d ?? ''
  const rows = (prices.data ?? []).filter((p) => p.priceDate >= shownFrom)
  const change = points.length > 1 && points[0].p !== 0 ? points[points.length - 1].p / points[0].p - 1 : null
  return (
    <>
      <header className="page-head">
        <div>
          <p className="crumb"><Link to="/assets">{t('assets.title')}</Link> › {app.label(asset.assetClassId)}</p>
          <h1>{asset.name}</h1>
          <p className="subtitle">{[asset.code, asset.isin, asset.priceKey, asset.currency, t(`assets.${asset.valuationMode}`)].filter(Boolean).join(' · ')}
            {asset.categoryTagIds.length > 0 && <> · {asset.categoryTagIds.map((c) => app.label(c)).join(' · ')}</>}
            {asset.url && <> · <a href={asset.url} target="_blank" rel="noreferrer" style={{ color: 'var(--accent)' }}>{t('positions.openLink')} <Icon.external /></a></>}</p>
        </div>
        <PeriodBar>
          {canEdit && <Button icon="edit" onClick={() => setEditing(true)}>{t('app.edit')}</Button>}
          {canEdit && <Button icon="plus" primary onClick={() => setPrice({ priceDate: today(), price: '', subscriptionPrice: '', comment: '' })}>{t('assets.addPrice')}</Button>}
        </PeriodBar>
      </header>
      <ErrorBox error={backfill.error ?? delPrice.error ?? del.error} />
      {asset.lastFetchFailed && <div className="alert warn">{t('assets.fetchFailed')}</div>}
      <ChartZoom>
        <section className="card">
          <div className="card-head">
            <h2>{t('assets.prices')}</h2>
            <div className="card-tools">
              {change != null && <span className={`small ${change > 0 ? 'gain' : change < 0 ? 'loss' : 'muted'}`}>{app.fmt.pct(change)} · {periodLabel}</span>}
              <span className="small muted">{t('assets.positions', { count: asset.positionCount })}</span>
              {points.length > 1 && <ExpandChart title={`${asset.name} · ${t('assets.prices')}`} zeroToggle trend={trend}>{(h) => <PriceChart points={points} trend={trend} height={h} />}</ExpandChart>}
            </div>
          </div>
          {points.length > 1 ? <PriceChart points={points} trend={trend} /> : <p className="muted">{t(all.length > 1 ? 'assets.noPriceInPeriod' : all.length ? 'assets.onePrice' : 'assets.noPrice')}</p>}
          {asset.priceSource !== 'MANUAL' && canEdit && (
            <form className="row" style={{ alignItems: 'end', marginTop: 16 }} onSubmit={(e) => { e.preventDefault(); backfill.mutate(undefined) }}>
              <Field label={t('app.from')}><input type="date" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} /></Field>
              <Field label={t('app.to')}><input type="date" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} /></Field>
              <Button icon="download" style={{ flex: '0 0 auto' }} disabled={backfill.isPending}>{t('assets.backfill')}</Button>
            </form>
          )}
          {backfill.data && <p className="small muted">{t('assets.backfillDone', { count: backfill.data.prices })}</p>}
        </section>
      </ChartZoom>
      <section className="card flush">
        <div className="table-scroll">
          <table className="data num">
            <thead><tr><th>{t('app.date')}</th><th>{t('assets.price')}</th><th>{t('assets.subscriptionPrice')}</th><th className="left">{t('assets.priceSource')}</th><th className="left">{t('app.comment')}</th><th /></tr></thead>
            <tbody>
              {rows.map((p) => (
                <tr key={p.assetPriceId}>
                  <td>{app.fmt.date(p.priceDate, 'short')}</td><td style={{ fontWeight: 500 }}>{app.fmt.price(p.price)}</td><td className="muted">{p.subscriptionPrice != null ? app.fmt.price(p.subscriptionPrice) : ''}</td>
                  <td className="left muted">{t(`assets.${p.source}`, { defaultValue: p.source })}</td><td className="left muted">{p.comment}</td>
                  <td style={{ whiteSpace: 'nowrap' }}>{canEdit && <>
                    <IconButton icon="edit" label={t('app.edit')} onClick={() => setPrice({ id: p.assetPriceId, priceDate: p.priceDate, price: String(p.price), subscriptionPrice: p.subscriptionPrice != null ? String(p.subscriptionPrice) : '', comment: p.comment ?? '' })} />
                    <IconButton icon="trash" label={t('app.delete')} danger onClick={() => delPrice.mutate(p.assetPriceId)} /></>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
      <ProjectionSettings asset={asset} />
      {app.permissions?.role === 'ADMIN' && asset.positionCount === 0 && <div><Button icon="trash" danger onClick={() => setDeleting(true)}>{t('app.delete')}</Button></div>}
      <Modal title={t('assets.edit')} open={editing} onClose={() => setEditing(false)} wide><AssetForm asset={asset} onDone={() => setEditing(false)} /></Modal>
      <Modal title={t('assets.addPrice')} open={price != null} onClose={() => setPrice(null)}>
        {price && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
            <ErrorBox error={save.error} />
            <div className="row">
              <Field label={t('app.date')}><input type="date" required value={price.priceDate} onChange={(e) => setPrice({ ...price, priceDate: e.target.value })} /></Field>
              <Field label={t('assets.price')}><input type="number" step="any" min="0" required value={price.price} onChange={(e) => setPrice({ ...price, price: e.target.value })} /></Field>
            </div>
            {asset.assetClassCode === 'SCPI' && <Field label={t('assets.subscriptionPrice')}><input type="number" step="any" min="0" value={price.subscriptionPrice} onChange={(e) => setPrice({ ...price, subscriptionPrice: e.target.value })} /></Field>}
            <Field label={t('app.comment')}><input value={price.comment} onChange={(e) => setPrice({ ...price, comment: e.target.value })} /></Field>
            <FormActions />
          </form>
        )}
      </Modal>
      {deleting && <Confirm text={t('app.confirmDelete', { name: asset.name })} onClose={() => setDeleting(false)} onConfirm={() => del.mutate(undefined)} />}
    </>
  )
}
