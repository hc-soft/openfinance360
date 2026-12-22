import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Asset, InheritedRate, Position, PositionDetail, PositionRate, PositionSummary } from '../api/types'
import { useApp } from '../lib/app'
import { isPlainBalance, num, tone } from '../lib/format'
import { Icon } from './Icons'
import { DcaPlan } from './OperationTools'
import { ErrorBox, Field } from './Ui'
import { Button, IconButton } from './Button'

/** One key figure of a position. */
export function Figure({ k, v, sub }: { k: string; v: ReactNode; sub?: ReactNode }) {
  return <div><p className="k">{k}</p><p className="v num">{v}</p>{sub && <p className="s muted num">{sub}</p>}</div>
}

/** Figures only a position has: cost basis and gains of a market asset, income, fees, gain share of withdrawals. */
export function PositionExtraFigures({ position: p, summary: s }: { position: Position; summary: PositionSummary }) {
  const app = useApp()
  const { t } = useTranslation()
  const market = p.valuationMode === 'MARKET_PRICE'
  return (
    <>
      {market && <Figure k={t('positions.costBasis')} v={app.fmt.money(s.costBasis, p.currency, 2)} />}
      {market && <div><p className="k">{t('positions.unrealised')}</p><p className={`v num ${tone(s.unrealisedGain)}`}>{app.fmt.signedMoney(s.unrealisedGain, p.currency)}</p></div>}
      {market && <div><p className="k">{t('positions.realised')}</p><p className={`v num ${tone(s.realisedGain)}`}>{app.fmt.signedMoney(s.realisedGain, p.currency)}</p></div>}
      {num(s.income) !== 0 && <Figure k={t('positions.income')} v={app.fmt.money(s.income, p.currency)} />}
      {num(s.feesAndTaxes) !== 0 && <Figure k={t('positions.feesTaxes')} v={app.fmt.money(s.feesAndTaxes, p.currency)} />}
      {num(s.withdrawalGainShare) !== 0 && <Figure k={t('positions.withdrawalGain')} v={app.fmt.money(s.withdrawalGainShare, p.currency)} sub={t('positions.withdrawalGainHint')} />}
    </>
  )
}

/**
 * What a position offers besides its figures and operations: its asset, its rates, its DCA plan.
 * [identity] adds the asset's label, class, ISIN and interest method, for a page whose header does not give them.
 */
export function PositionPanels({ detail, sources, write, identity, tools }: { detail: PositionDetail; sources: Position[]; write: boolean; identity?: boolean; tools?: ReactNode }) {
  const p = detail.position
  const rated = p.valuationMode !== 'MARKET_PRICE' && !isPlainBalance(p)
  return (
    <>
      <div className="grid-2" style={{ alignItems: 'flex-start' }}>
        <AssetCard position={p} identity={identity} tools={tools} />
        {rated && <Rates positionId={p.positionId} rates={detail.rates} inherited={detail.inheritedRates ?? []} write={write} />}
      </div>
      <DcaPlan position={p} sources={sources} write={write} />
    </>
  )
}

function AssetCard({ position: p, identity, tools }: { position: Position; identity?: boolean; tools?: ReactNode }) {
  const app = useApp()
  const { t } = useTranslation()
  const asset = useGet<Asset>(`/assets/${p.assetId}`).data
  return (
    <section className="card">
      <h2 style={{ marginBottom: 12 }}>{t('positions.assetInfo')}</h2>
      {asset && (
        <div className="form">
          <p style={{ margin: 0 }}><Link to={`/assets/${asset.assetId}`}>{asset.name}</Link></p>
          {identity && <p className="small muted" style={{ margin: 0 }}>{[p.assetCode, app.label(p.assetClassId), asset.isin, p.interestMethod !== 'NONE' && t(`assets.${p.interestMethod}`)].filter(Boolean).join(' · ')}</p>}
          <p className="small muted" style={{ margin: 0 }}>{t(`assets.${asset.valuationMode}`)} · {t(`assets.${asset.priceSource}`)}{asset.priceKey ? ` · ${asset.priceKey}` : ''}</p>
          {asset.lastPrice != null && <p className="small" style={{ margin: 0 }}>{t('assets.lastPrice')}: <span className="num">{app.fmt.number(asset.lastPrice, 4)}</span> · {app.fmt.date(asset.lastPriceDate)}</p>}
          {p.categoryTagIds.length > 0 && (
            <p className="small" style={{ margin: 0 }}>{t('assets.categories')}: {p.categoryTagIds.map((c) => app.label(c)).join(' · ')}</p>
          )}
          {asset.url && <a href={asset.url} target="_blank" rel="noreferrer" className="small" style={{ color: 'var(--accent)', display: 'inline-flex', gap: 4 }}>{t('positions.openLink')} <Icon.external /></a>}
        </div>
      )}
      {tools}
    </section>
  )
}

function Rates({ positionId, rates, inherited, write }: { positionId: number; rates: PositionRate[]; inherited: InheritedRate[]; write: boolean }) {
  const app = useApp()
  const { t } = useTranslation()
  const [f, setF] = useState({ annualRate: '', effectiveDate: '', endDate: '', comment: '' })
  const add = useWrite(() => api('POST', `/positions/${positionId}/rates`, {
    annualRate: Number(f.annualRate) / 100, effectiveDate: f.effectiveDate, endDate: f.endDate || null, comment: f.comment || null,
  }), () => setF({ annualRate: '', effectiveDate: '', endDate: '', comment: '' }))
  const del = useWrite((id: number) => api('DELETE', `/positions/${positionId}/rates/${id}`))
  return (
    <section className="card">
      <h2 style={{ marginBottom: 12 }}>{t('positions.rateHistory')}</h2>
      <ErrorBox error={add.error} />
      {rates.length === 0 && inherited.length === 0 && <p className="muted">{t('positions.noRates')}</p>}
      {[...inherited].reverse().map((r, i) => (
        <div key={`inh-${i}`} className="alloc-row">
          <span className="num" style={{ width: 70, fontWeight: 500 }}>{app.fmt.pct(r.annualRate, false)}</span>
          <span className="grow small">{app.fmt.date(r.effectiveDate)}{r.endDate ? ` → ${app.fmt.date(r.endDate)}` : ''}{r.comment ? ` · ${r.comment}` : ''}</span>
          <span className="small muted">{t(r.source === 'TYPE' ? 'assetTypes.fromType' : 'positions.fromAsset', { name: r.ownerName })}</span>
        </div>
      ))}
      {inherited.length > 0 && <p className="small muted" style={{ margin: '6px 0 0' }}>{t('positions.inheritedHint')}</p>}
      {[...rates].reverse().map((r) => (
        <div key={r.positionRateId} className="alloc-row">
          <span className="num" style={{ width: 70, fontWeight: 500 }}>{app.fmt.pct(r.annualRate, false)}</span>
          <span className="grow small">{app.fmt.date(r.effectiveDate)}{r.endDate ? ` → ${app.fmt.date(r.endDate)}` : ''}{r.comment ? ` · ${r.comment}` : ''}</span>
          {write && <IconButton icon="trash" label={t('app.delete')} danger onClick={() => del.mutate(r.positionRateId)} />}
        </div>
      ))}
      {write && (
        <form className="form" style={{ marginTop: 14 }} onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
          <div className="row">
            <Field label={t('positions.annualRate')}><input type="number" step="any" required value={f.annualRate} onChange={(e) => setF({ ...f, annualRate: e.target.value })} /></Field>
            <Field label={t('positions.effectiveDate')}><input type="date" required value={f.effectiveDate} onChange={(e) => setF({ ...f, effectiveDate: e.target.value })} /></Field>
            <Field label={t('positions.endDate')}><input type="date" value={f.endDate} onChange={(e) => setF({ ...f, endDate: e.target.value })} /></Field>
          </div>
          <Field label={t('app.comment')}><input value={f.comment} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
          <div className="form-actions"><Button icon="plus">{t('positions.addRate')}</Button></div>
        </form>
      )}
    </section>
  )
}
