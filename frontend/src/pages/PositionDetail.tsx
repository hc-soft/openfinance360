import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Asset, InheritedRate, Operation, Position, PositionDetail as Detail, PositionRate } from '../api/types'
import { IncomeForm, OperationForm, PositionForm, TransferForm } from '../components/Forms'
import { Icon } from '../components/Icons'
import { PrivacyToggle } from '../components/Layout'
import { DcaPlan } from '../components/OperationTools'
import { OperationTable } from '../components/OperationList'
import { Confirm, ErrorBox, Field, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { forecastBalance, isPlainBalance, num, today, tone } from '../lib/format'

export default function PositionDetail() {
  const id = Number(useParams().id)
  const app = useApp()
  const { t } = useTranslation()
  const nav = useNavigate()
  const [modal, setModal] = useState<'op' | 'transfer' | 'income' | 'edit' | 'delete' | null>(null)
  const q = useGet<Detail>(`/positions/${id}`)
  const ops = useGet<Operation[]>(`/operations?positionId=${id}`)
  const all = useGet<Position[]>('/positions')
  const asset = useGet<Asset>(q.data ? `/assets/${q.data.position.assetId}` : null)
  const del = useWrite(() => api('DELETE', `/positions/${id}`), () => nav(`/accounts/${q.data?.position.accountId}`))
  if (q.error) return <ErrorBox error={q.error} />
  if (!q.data) return <Loading />
  const { position: p, summary: s } = q.data
  const write = app.canWrite(p.accountId)
  const writable = (all.data ?? []).filter((x) => app.canWrite(x.accountId))
  const market = p.valuationMode === 'MARKET_PRICE'
  // Current account (no interest): the value is the balance; show what is planned instead of gains.
  const plain = isPlainBalance(p)
  const forecast = forecastBalance(s.value, ops.data ?? [], today())
  const fig = (k: string, v: React.ReactNode, sub?: React.ReactNode) => (
    <div><p className="k">{k}</p><p className="v num">{v}</p>{sub && <p className="s muted num">{sub}</p>}</div>
  )
  return (
    <>
      <header className="page-head">
        <div>
          <p className="crumb"><Link to="/accounts">{t('accounts.title')}</Link> › <Link to={`/accounts/${p.accountId}`}>{p.accountName}</Link></p>
          <h1>{p.assetName}</h1>
          <p className="subtitle">{[p.assetCode, app.label(p.assetClassId), asset.data?.isin, p.currency, p.interestMethod !== 'NONE' && t(`assets.${p.interestMethod}`)].filter(Boolean).join(' · ')}</p>
        </div>
        <div className="toolbar">
          <PrivacyToggle />
          {write && <button className="btn" onClick={() => setModal('edit')}>{t('app.edit')}</button>}
          {write && <button className="btn" onClick={() => setModal('transfer')}>{t('accounts.transfer')}</button>}
          {write && !plain && <button className="btn" onClick={() => setModal('income')}>{t('positions.incomeAction')}</button>}
          {write && <button className="btn primary" onClick={() => setModal('op')}>{t('accounts.newOperation')}</button>}
        </div>
      </header>
      {plain ? (
        <section className="figures" aria-label={t('positions.figures')}>
          <div><p className="k">{t('accounts.balance')}</p><p className="v big num">{app.fmt.money(s.value, p.currency)}</p></div>
          <div><p className="k">{t('accounts.forecastBalance')}</p><p className={`v num${forecast.value < 0 ? ' loss' : ''}`}>{app.fmt.money(forecast.value, p.currency)}</p>
            <p className="s muted">{forecast.count ? t('accounts.plannedOps', { count: forecast.count }) : t('accounts.noPlannedOps')}</p></div>
        </section>
      ) : (
      <section className="figures" aria-label={t('positions.figures')}>
        <div><p className="k">{t('positions.value')}</p><p className="v big num">{app.fmt.money(s.value, p.currency)}</p>
          {market && <p className="s muted num">{app.fmt.number(s.quantity, 4)} × {app.fmt.number(s.price, 4)}</p>}</div>
        {fig(t('positions.deposits'), app.fmt.money(s.netDeposits, p.currency))}
        <div><p className="k">{t('positions.totalGain')}</p><p className={`v num ${tone(s.totalGain)}`}>{app.fmt.signedMoney(s.totalGain, p.currency)}</p><p className={`s num ${tone(s.simpleReturn)}`}>{app.fmt.pct(s.simpleReturn)}</p></div>
        <div><p className="k">TWR</p><p className={`v num ${tone(s.twr)}`}>{app.fmt.pct(s.twr)}</p><p className="s muted num">{t('accounts.xirr')} {app.fmt.pct(s.xirr)}</p></div>
        {market && fig(t('positions.costBasis'), app.fmt.money(s.costBasis, p.currency, 2))}
        {market && <div><p className="k">{t('positions.unrealised')}</p><p className={`v num ${tone(s.unrealisedGain)}`}>{app.fmt.signedMoney(s.unrealisedGain, p.currency)}</p></div>}
        {market && <div><p className="k">{t('positions.realised')}</p><p className={`v num ${tone(s.realisedGain)}`}>{app.fmt.signedMoney(s.realisedGain, p.currency)}</p></div>}
        {num(s.income) !== 0 && fig(t('positions.income'), app.fmt.money(s.income, p.currency))}
        {num(s.feesAndTaxes) !== 0 && fig(t('positions.feesTaxes'), app.fmt.money(s.feesAndTaxes, p.currency))}
        {!market && p.interestMethod !== 'NONE' && fig(t('positions.accrued'), app.fmt.money(s.accruedInterest, p.currency, 2),
          t('dash.interestNet', { amount: app.fmt.money(num(s.accruedInterest) * (1 - num(p.socialChargesRate)), p.currency, 2) }))}
        {num(s.withdrawalGainShare) !== 0 && fig(t('positions.withdrawalGain'), app.fmt.money(s.withdrawalGainShare, p.currency), t('positions.withdrawalGainHint'))}
      </section>
      )}
      <div className="grid-2" style={{ alignItems: 'flex-start' }}>
        <section className="card">
          <h2 style={{ marginBottom: 12 }}>{t('positions.assetInfo')}</h2>
          {asset.data && (
            <div className="form">
              <p style={{ margin: 0 }}><Link to={`/assets/${asset.data.assetId}`}>{asset.data.name}</Link></p>
              <p className="small muted" style={{ margin: 0 }}>{t(`assets.${asset.data.valuationMode}`)} · {t(`assets.${asset.data.priceSource}`)}{asset.data.priceKey ? ` · ${asset.data.priceKey}` : ''}</p>
              {asset.data.lastPrice != null && <p className="small" style={{ margin: 0 }}>{t('assets.lastPrice')}: <span className="num">{app.fmt.number(asset.data.lastPrice, 4)}</span> · {app.fmt.date(asset.data.lastPriceDate)}</p>}
              {q.data.position.categoryTagIds.length > 0 && (
                <p className="small" style={{ margin: 0 }}>{t('assets.categories')}: {q.data.position.categoryTagIds.map((c) => app.label(c)).join(' · ')}</p>
              )}
              {asset.data.url && <a href={asset.data.url} target="_blank" rel="noreferrer" className="small" style={{ color: 'var(--accent)', display: 'inline-flex', gap: 4 }}>{t('positions.openLink')} <Icon.external /></a>}
            </div>
          )}
        </section>
        {!market && !plain && <Rates positionId={id} rates={q.data.rates} inherited={q.data.inheritedRates ?? []} write={write} />}
      </div>
      <DcaPlan position={p} sources={writable} write={write} />
      <section className="card flush">
        <div className="card-head"><h2>{t('accounts.operations')}</h2></div>
        <OperationTable ops={ops.data ?? []} positions={writable} showAccount={false} />
      </section>
      {write && <div><button className="btn danger" onClick={() => setModal('delete')}>{t('app.delete')}</button></div>}
      <Modal title={t('ops.new')} open={modal === 'op'} onClose={() => setModal(null)}><OperationForm positions={writable} positionId={id} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.transferTitle')} open={modal === 'transfer'} onClose={() => setModal(null)}><TransferForm positions={writable} from={id} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.incomeTitle')} open={modal === 'income'} onClose={() => setModal(null)}><IncomeForm positions={writable} source={id} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('app.edit')} open={modal === 'edit'} onClose={() => setModal(null)}><PositionForm accountId={p.accountId} position={p} onDone={() => setModal(null)} /></Modal>
      {modal === 'delete' && <Confirm text={t('app.confirmDelete', { name: p.assetName })} onClose={() => setModal(null)} onConfirm={() => del.mutate(undefined)} />}
      <ErrorBox error={del.error} />
    </>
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
          {write && <button className="btn ghost small danger" onClick={() => del.mutate(r.positionRateId)}>{t('app.delete')}</button>}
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
          <div className="form-actions"><button className="btn">{t('positions.addRate')}</button></div>
        </form>
      )}
    </section>
  )
}
