import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, Navigate, useNavigate, useParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Asset, Operation, Position, PositionDetail as Detail } from '../api/types'
import { IncomeForm, OperationForm, PositionForm, TransferForm } from '../components/Forms'
import { PrivacyToggle } from '../components/Layout'
import { OperationTable } from '../components/OperationList'
import { Figure, PositionExtraFigures, PositionPanels } from '../components/PositionPanels'
import { Confirm, ErrorBox, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { useShortcut } from '../lib/shortcuts'
import { forecastBalance, isPlainBalance, num, solePosition, today, tone } from '../lib/format'
import { Button } from '../components/Button'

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
  useShortcut('n', () => setModal('op'), q.data != null && all.data != null && app.canWrite(q.data.position.accountId))
  if (q.error) return <ErrorBox error={q.error} />
  if (all.error) return <ErrorBox error={all.error} />
  if (!q.data || !all.data) return <Loading />
  const { position: p, summary: s } = q.data
  // The only position of its account: the account page shows everything about it.
  if (solePosition(all.data.filter((x) => x.accountId === p.accountId))?.positionId === id) return <Navigate to={`/accounts/${p.accountId}`} replace />
  const write = app.canWrite(p.accountId)
  const writable = all.data.filter((x) => app.canWrite(x.accountId))
  const market = p.valuationMode === 'MARKET_PRICE'
  // Current account (no interest): the value is the balance; show what is planned instead of gains.
  const plain = isPlainBalance(p)
  const forecast = forecastBalance(s.value, ops.data ?? [], today())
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
          {write && <Button icon="edit" onClick={() => setModal('edit')}>{t('app.edit')}</Button>}
          {write && <Button icon="operations" onClick={() => setModal('transfer')}>{t('accounts.transfer')}</Button>}
          {write && !plain && <Button icon="income" onClick={() => setModal('income')}>{t('positions.incomeAction')}</Button>}
          {write && <Button icon="plus" primary title={t('ops.newShortcut')} aria-keyshortcuts="N" onClick={() => setModal('op')}>{t('accounts.newOperation')}</Button>}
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
        <Figure k={t('positions.deposits')} v={app.fmt.money(s.netDeposits, p.currency)} />
        <div><p className="k">{t('positions.totalGain')}</p><p className={`v num ${tone(s.totalGain)}`}>{app.fmt.signedMoney(s.totalGain, p.currency)}</p><p className={`s num ${tone(s.totalGainPct)}`} title={t('dash.totalGainPctHint')}>{app.fmt.pct(s.totalGainPct)}</p></div>
        <div><p className="k">TWR</p><p className={`v num ${tone(s.twr)}`}>{app.fmt.pct(s.twr)}</p><p className="s muted num">{t('accounts.xirr')} {app.fmt.pct(s.xirr)}</p></div>
        <PositionExtraFigures position={p} summary={s} />
        {!market && p.interestMethod !== 'NONE' && <Figure k={t('positions.accrued')} v={app.fmt.money(num(s.accruedInterest) * (1 - num(p.socialChargesRate)), p.currency, 2)}
          sub={t('positions.accruedGross', { amount: app.fmt.money(s.accruedInterest, p.currency, 2), rate: app.fmt.number(num(p.socialChargesRate) * 100, 1) + ' %' })} />}
      </section>
      )}
      <PositionPanels detail={q.data} sources={writable} write={write} />
      <section className="card flush">
        <div className="card-head"><h2>{t('accounts.operations')}</h2></div>
        <OperationTable ops={ops.data ?? []} positions={writable} showAccount={false} />
      </section>
      {write && <div><Button icon="trash" danger onClick={() => setModal('delete')}>{t('app.delete')}</Button></div>}
      <Modal title={t('ops.new')} open={modal === 'op'} onClose={() => setModal(null)}><OperationForm positions={writable} positionId={id} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.transferTitle')} open={modal === 'transfer'} onClose={() => setModal(null)}><TransferForm positions={writable} from={id} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.incomeTitle')} open={modal === 'income'} onClose={() => setModal(null)}><IncomeForm positions={writable} source={id} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('app.edit')} open={modal === 'edit'} onClose={() => setModal(null)}><PositionForm accountId={p.accountId} position={p} onDone={() => setModal(null)} /></Modal>
      {modal === 'delete' && <Confirm text={t('app.confirmDelete', { name: p.assetName })} onClose={() => setModal(null)} onConfirm={() => del.mutate(undefined)} />}
      <ErrorBox error={del.error} />
    </>
  )
}
