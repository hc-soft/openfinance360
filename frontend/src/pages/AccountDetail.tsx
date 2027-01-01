import { useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { AccountWithFigures, CardOverview, LinkedBankAccount, Member, Operation, Position, PositionDetail, PositionLine, SeriesPoint } from '../api/types'
import { BankDetailsPanel } from '../components/BankDetails'
import { CardStatements, LinkedCards } from '../components/Cards'
import { ExpandChart, useTrendMode, ValueChart, ValueLegend } from '../components/Charts'
import { ChartZoom } from '../components/ChartZoom'
import { AccountForm, BankIdentityLine, CARD_TYPE, IncomeForm, OperationForm, PositionForm, TransferForm } from '../components/Forms'
import { PrivacyToggle } from '../components/Layout'
import { OperationTable } from '../components/OperationList'
import { OperationTypeIcon } from '../components/OperationTypeIcon'
import { DueTemplates, ImportForm, RecurringEditor } from '../components/OperationTools'
import { PositionExtraFigures, PositionPanels } from '../components/PositionPanels'
import { Confirm, ErrorBox, Field, Loading, Modal, StickyTitle, Tabs } from '../components/Ui'
import { useApp } from '../lib/app'
import { useShortcut } from '../lib/shortcuts'
import { forecastBalance, isPlainBalance, num, OP_DIGITS, solePosition, today, tone } from '../lib/format'
import { Button, IconButton } from '../components/Button'

type Tab = 'positions' | 'operations' | 'access'

export default function AccountDetail() {
  const id = Number(useParams().id)
  const app = useApp()
  const { t } = useTranslation()
  const nav = useNavigate()
  const [tab, setTab] = useState<Tab | null>(null)
  const [modal, setModal] = useState<'edit' | 'op' | 'transfer' | 'position' | 'delete' | 'import' | 'recurring' | 'income' | 'editPosition' | 'deletePosition' | 'rib' | null>(null)
  const [showClosed, setShowClosed] = useState(false)
  const titleRef = useRef<HTMLHeadingElement>(null)
  const acc = useGet<AccountWithFigures>(`/accounts/${id}`)
  const positions = useGet<Position[]>(`/accounts/${id}/positions`)
  const allPositions = useGet<Position[]>('/positions')
  const lines = useGet<PositionLine[]>(`/dashboard/positions?accounts=${id}&currency=${acc.data?.account.currency ?? ''}`)
  const ops = useGet<Operation[]>(`/operations?accountId=${id}`)
  const series = useGet<{ date: string; value: number; netDeposits: number; cumulativeGain: number }[]>(`/accounts/${id}/series?period=ALL`)
  const bankAccounts = useGet<LinkedBankAccount[]>(`/bank-sync/linked?accountId=${id}`)
  const del = useWrite(() => api('DELETE', `/accounts/${id}`), () => nav('/accounts'))
  // Account that comes down to one position (current account, savings): its functions are on this page, without a list of one line.
  const sole = solePosition(positions.data ?? [])
  const detail = useGet<PositionDetail>(sole ? `/positions/${sole.positionId}` : null)
  const delPosition = useWrite((positionId: number) => api('DELETE', `/positions/${positionId}`), () => { setModal(null); setTab(null) })
  // A deferred debit card shows its statements; a current account, the cards it pays.
  const isCard = acc.data?.account.accountTypeCode === CARD_TYPE
  const card = useGet<CardOverview>(isCard ? `/accounts/${id}/card` : null)
  const cards = useGet<CardOverview[]>(acc.data && !isCard ? `/accounts/${id}/cards` : null)
  const cardsToDebit = (cards.data ?? []).reduce((sum, c) => sum + num(c.toDebit), 0)
  const trend = useTrendMode(acc.data?.account.trendMode)
  useShortcut('n', () => setModal('op'), acc.data?.account.access === 'WRITE' && (positions.data?.length ?? 0) > 0)
  if (acc.error || positions.error) return <ErrorBox error={acc.error ?? positions.error} />
  if (!acc.data || !positions.data) return <Loading />
  const { account: a, figures: f } = acc.data
  const write = a.access === 'WRITE'
  const writable = (allPositions.data ?? []).filter((p) => app.canWrite(p.accountId))
  const accountPositions = positions.data
  const lineById = new Map((lines.data ?? []).map((l) => [l.positionId, l]))
  // The operations list names the position only if there are several; a closed one counts when it has operations listed.
  const showPosition = !sole || (ops.data ?? []).some((o) => o.positionId !== sole.positionId)
  const visiblePositions = accountPositions.filter((p) => p !== sole && (showClosed || !p.closed))
  // Current account: every open line is a balance without interest. Value = balance, net deposits and gains say nothing.
  const openPositions = accountPositions.filter((p) => !p.closed)
  const usable = openPositions.length > 0 ? openPositions : sole ? [sole] : []
  const plain = usable.length > 0 && usable.every(isPlainBalance)
  const summary = detail.data?.summary
  const market = sole?.valuationMode === 'MARKET_PRICE'
  const shownTab = tab ?? (sole ? 'operations' : 'positions')
  const forecast = forecastBalance(f.value, ops.data ?? [], today())
  const positionList = (
    <section className="card flush wide">
      {visiblePositions.length === 0 ? !sole && <div className="empty">{t('positions.noPositions')}</div> : (
        <div className="table-scroll">
          <table className="data num" style={{ minWidth: plain ? undefined : 640 }}>
            <thead><tr><th>{t('positions.support')}</th>{!plain && <th>{t('positions.qtyPrice')}</th>}<th>{plain ? t('accounts.balance') : t('positions.value')}</th>{!plain && <><th>{t('positions.deposits')}</th><th>{t('positions.gain')}</th></>}<th>{t('positions.weight')}</th></tr></thead>
            <tbody>
              {visiblePositions.map((p) => {
                const l = lineById.get(p.positionId)
                return (
                  <tr key={p.positionId} className="clickable" onClick={() => nav(`/positions/${p.positionId}`)}>
                    <td className="name"><Link to={`/positions/${p.positionId}`}>{p.assetName}</Link><span className="sub">{app.label(p.assetClassId)}{p.interestMethod !== 'NONE' ? ` · ${t(`assets.${p.interestMethod}`)}` : ''}{p.closed ? ` · ${t('positions.closed')}` : ''}</span></td>
                    {!plain && <td className="muted">{l?.quantity != null ? `${app.fmt.number(l.quantity, 3)} · ${app.fmt.price(l.price)}` : '—'}</td>}
                    <td style={{ fontWeight: 500 }}>{app.fmt.money(l?.value, p.currency)}{l?.estimated && <span className="sub">{t('app.estimated')}</span>}</td>
                    {!plain && <td className="muted">{app.fmt.money(l?.netDeposits, p.currency)}</td>}
                    {!plain && <td className={tone(l?.totalGain)}>{app.fmt.signedMoney(l?.totalGain, p.currency)}<span className="sub" title={t('dash.totalGainPctHint')}>{app.fmt.pct(l?.totalGainPct)}</span></td>}
                    <td className="muted">{app.fmt.pct(l?.weight, false)}</td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}
      <div className="toolbar" style={{ padding: '12px 20px' }}>
        {write && !sole && <Button icon="plus" small onClick={() => setModal('position')}>{t('accounts.addPosition')}</Button>}
        <label className="check small muted"><input type="checkbox" checked={showClosed} onChange={(e) => setShowClosed(e.target.checked)} />{t('positions.showClosed')}</label>
      </div>
    </section>
  )
  return (
    <>
      <StickyTitle anchor={titleRef}>
        <span className="name">{a.name}</span>
        <span className="tail">
          <span className="num muted">{app.fmt.money(f.value, a.currency)}</span>
          {write && <Button icon="plus" small primary disabled={accountPositions.length === 0} onClick={() => setModal('op')}>{t('accounts.newOperation')}</Button>}
        </span>
      </StickyTitle>
      <header className="page-head">
        <div>
          <p className="crumb"><Link to="/accounts">{t('accounts.title')}</Link> › {app.label(a.accountTypeId)}</p>
          <h1 ref={titleRef}>{a.name}</h1>
          <p className="subtitle">
            {[a.institution, t('accounts.holderLabel', { name: a.holderName }), a.openingDate && t('accounts.openedOn', { date: app.fmt.date(a.openingDate, 'long') }), a.currency].filter(Boolean).join(' · ')}
          </p>
          {(bankAccounts.data ?? []).map((b) => <p key={b.externalAccountId} className="subtitle small"><BankIdentityLine account={b} /></p>)}
        </div>
        <div className="toolbar">
          <PrivacyToggle />
          {write && <Button icon="edit" onClick={() => setModal('edit')}>{t('app.edit')}</Button>}
          {write && !isCard && <Button icon="bank" onClick={() => setModal('rib')}>{t('rib.button')}</Button>}
          {write && <Button icon="operations" onClick={() => setModal('transfer')}>{t('accounts.transfer')}</Button>}
          {write && sole && !plain && <Button icon="income" onClick={() => setModal('income')}>{t('positions.incomeAction')}</Button>}
          {write && <Button icon="plus" primary title={t('ops.newShortcut')} aria-keyshortcuts="N" disabled={accountPositions.length === 0} onClick={() => setModal('op')}>{t('accounts.newOperation')}</Button>}
        </div>
      </header>
      {isCard ? (
        card.data && <section aria-label={t('card.toDebit')} className="figures">
          <div><p className="k">{t('card.toDebit')}</p><p className="v big num">{app.fmt.money(card.data.toDebit, a.currency)}</p></div>
          <div><p className="k">{t('card.nextDebit')}</p><p className="v num">{card.data.nextDebitDate ? app.fmt.money(card.data.nextDebitAmount, a.currency) : '—'}</p>
            {card.data.nextDebitDate && <p className="s muted">{t('card.debitOn', { date: app.fmt.date(card.data.nextDebitDate, 'long') })}</p>}</div>
        </section>
      ) : plain ? (
        <section aria-label={t('accounts.balance')} className="figures">
          <div><p className="k">{t('accounts.balance')}</p><p className="v big num">{app.fmt.money(f.value, a.currency)}</p></div>
          <div><p className="k">{t('accounts.forecastBalance')}</p><p className={`v num${forecast.value - cardsToDebit < 0 ? ' loss' : ''}`}>{app.fmt.money(forecast.value - cardsToDebit, a.currency)}</p>
            <p className="s muted">{forecast.count ? t('accounts.plannedOps', { count: forecast.count }) : cardsToDebit ? '' : t('accounts.noPlannedOps')}
              {cardsToDebit !== 0 && <>{forecast.count ? ' · ' : ''}{t('card.included', { amount: app.fmt.money(cardsToDebit, a.currency) })}</>}</p></div>
        </section>
      ) : (
      <section aria-label={t('accounts.value')} className="figures">
        <div><p className="k">{t('accounts.value')}</p><p className="v big num">{app.fmt.money(f.value, a.currency)}</p>
          {market && summary && <p className="s muted num">{app.fmt.number(summary.quantity, 4)} × {app.fmt.price(summary.price)}</p>}</div>
        <div><p className="k">{t('accounts.netDeposits')}</p><p className="v num">{app.fmt.money(f.netDeposits, a.currency)}</p></div>
        <div><p className="k">{t('dash.totalGain')}</p><p className={`v num ${tone(f.totalGain)}`}>{app.fmt.signedMoney(f.totalGain, a.currency)}</p><p className={`s num ${tone(f.totalGainPct)}`} title={t('dash.totalGainPctHint')}>{app.fmt.pct(f.totalGainPct)}</p></div>
        <div><p className="k">{t('accounts.twrSinceOpening')}</p><p className={`v num ${tone(f.twr)}`}>{app.fmt.pct(f.twr)}</p><p className="s muted num">{t('accounts.xirr')} {app.fmt.pct(f.xirr)}</p></div>
        {sole && summary && <PositionExtraFigures position={sole} summary={summary} />}
        {num(f.accruedInterest) > 0 && (
          <div><p className="k">{t('accounts.estimatedInterest')}</p><p className="v num">{app.fmt.money(f.accruedInterest, a.currency)}</p>
            <p className="s muted num">{t('dash.interestNet', { amount: app.fmt.money(f.accruedInterestNet, a.currency) })}</p></div>
        )}
      </section>
      )}
      {isCard && card.data && <CardStatements card={card.data} write={write} onSetup={() => setModal('edit')} />}
      {!isCard && <LinkedCards account={a} cards={cards.data ?? []} />}
      {series.data && series.data.length > 1 && (
        <ChartZoom>
          <section className="card">
            <div className="card-head">
              <h2>{plain ? t('accounts.balanceEvolution') : t('dash.evolution')}</h2>
              <div className="card-tools">
                <ValueLegend trend={trend} balanceOnly={plain} />
                <ExpandChart title={`${a.name} · ${t('dash.evolution')}`} zeroToggle trend={trend}>
                  {(h) => <><div style={{ marginBottom: 12 }}><ValueLegend trend={trend} balanceOnly={plain} /></div><ValueChart points={series.data as unknown as SeriesPoint[]} trend={trend} height={h} balanceOnly={plain} /></>}
                </ExpandChart>
              </div>
            </div>
            <ValueChart points={series.data as unknown as SeriesPoint[]} trend={trend} height={200} balanceOnly={plain} />
          </section>
        </ChartZoom>
      )}
      <Tabs<Tab> label={a.name} value={shownTab} onChange={setTab} tabs={sole ? [
        { id: 'operations', label: t('accounts.operations') }, { id: 'positions', label: t('positions.support') }, { id: 'access', label: t('accounts.access') },
      ] : [
        { id: 'positions', label: t('accounts.positions') }, { id: 'operations', label: t('accounts.operations') }, { id: 'access', label: t('accounts.access') },
      ]} />
      {shownTab === 'positions' && sole && <>
        <ErrorBox error={detail.error ?? delPosition.error} />
        {detail.data && (
          <PositionPanels detail={detail.data} sources={writable} write={write} identity tools={write && (
            <div className="toolbar" style={{ marginTop: 14 }}>
              <Button icon="edit" small onClick={() => setModal('editPosition')}>{t('positions.edit')}</Button>
              <Button icon="plus" small onClick={() => setModal('position')}>{t('accounts.addPosition')}</Button>
              <Button icon="trash" ghost small danger onClick={() => setModal('deletePosition')}>{t('positions.delete')}</Button>
            </div>
          )} />
        )}
        {accountPositions.length > 1 && positionList}
      </>}
      {shownTab === 'positions' && !sole && (
        <div className="grid-2" style={{ alignItems: 'flex-start' }}>
          {positionList}
          <section className="card">
            <div className="card-head"><h2>{t('accounts.latestOps')}</h2><Button icon="arrowRight" ghost small onClick={() => setTab('operations')}>{t('app.seeAll')}</Button></div>
            {(ops.data ?? []).slice(0, 6).map((o) => (
              <div key={o.operationId} className="list-row">
                <span className="num small muted">{app.fmt.date(o.operationDate, 'short')}</span>
                <div style={{ minWidth: 0 }}><p style={{ display: 'flex', alignItems: 'center', gap: 8 }}><OperationTypeIcon op={o} /><span style={{ fontWeight: 500 }}>{o.assetCode}</span></p>{o.payee && <p className="small">{o.payee}</p>}{o.comment && <p className="small muted">{o.comment}</p>}</div>
                <span className={`num ${o.operationTypeCode === 'VALUATION' ? '' : tone(o.amount)}`} style={{ fontWeight: 500 }}>
                  {o.operationTypeCode === 'VALUATION' ? app.fmt.money(o.amount, a.currency, OP_DIGITS) : app.fmt.signedMoney(o.amount, a.currency, OP_DIGITS)}
                </span>
              </div>
            ))}
            {ops.data?.length === 0 && <p className="muted">{t('ops.empty')}</p>}
          </section>
        </div>
      )}
      {shownTab === 'operations' && <>
        <DueTemplates positionIds={accountPositions.map((p) => p.positionId)} />
        {write && accountPositions.length > 0 && (
          <div className="toolbar">
            <Button icon="upload" onClick={() => setModal('import')}>{t('app.import')}</Button>
            <Button icon="operations" onClick={() => setModal('transfer')}>{t('accounts.transfer')}</Button>
            <Button icon="repeat" onClick={() => setModal('recurring')}>{t('ops.recurring')}</Button>
            <Button icon="plus" primary title={t('ops.newShortcut')} aria-keyshortcuts="N" onClick={() => setModal('op')}>{t('accounts.newOperation')}</Button>
          </div>
        )}
        <section className="card flush"><OperationTable ops={ops.data ?? []} positions={writable} showAccount={showPosition} /></section>
      </>}
      {shownTab === 'access' && <AccessTab accountId={id} canManage={app.permissions?.role === 'ADMIN' || write} />}
      {write && app.permissions?.role === 'ADMIN' && <div><Button icon="trash" danger onClick={() => setModal('delete')}>{t('accounts.delete')}</Button></div>}

      <Modal title={t('accounts.edit')} open={modal === 'edit'} onClose={() => setModal(null)}><AccountForm account={a} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('rib.title')} open={modal === 'rib'} onClose={() => setModal(null)}><BankDetailsPanel account={a} /></Modal>
      <Modal title={t('ops.new')} open={modal === 'op'} onClose={() => setModal(null)}><OperationForm positions={usable.concat(writable.filter((p) => p.accountId !== id))} positionId={usable[0]?.positionId} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.transferTitle')} open={modal === 'transfer'} onClose={() => setModal(null)}><TransferForm positions={writable} from={(sole ?? accountPositions[0])?.positionId} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.importTitle')} open={modal === 'import'} onClose={() => setModal(null)} wide><ImportForm positions={usable} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.recurring')} open={modal === 'recurring'} onClose={() => setModal(null)} wide><RecurringEditor positions={usable} destinations={writable} /></Modal>
      <Modal title={t('positions.new')} open={modal === 'position'} onClose={() => setModal(null)}><PositionForm accountId={id} onDone={() => setModal(null)} /></Modal>
      {sole && <Modal title={t('ops.incomeTitle')} open={modal === 'income'} onClose={() => setModal(null)}><IncomeForm positions={writable} source={sole.positionId} onDone={() => setModal(null)} /></Modal>}
      {sole && <Modal title={t('positions.edit')} open={modal === 'editPosition'} onClose={() => setModal(null)}><PositionForm accountId={id} position={sole} onDone={() => setModal(null)} /></Modal>}
      {sole && modal === 'deletePosition' && <Confirm text={t('app.confirmDelete', { name: sole.assetName })} onClose={() => setModal(null)} onConfirm={() => delPosition.mutate(sole.positionId)} />}
      {modal === 'delete' && <Confirm text={t('accounts.deleteConfirm', { name: a.name })} onClose={() => setModal(null)} onConfirm={() => del.mutate(undefined)} />}
    </>
  )
}

function AccessTab({ accountId, canManage }: { accountId: number; canManage: boolean }) {
  const { t } = useTranslation()
  const app = useApp()
  const perms = useGet<{ userId: number; email: string; name: string; accessLevel: string }[]>(`/accounts/${accountId}/permissions`)
  const members = useGet<Member[]>(app.permissions?.role === 'ADMIN' ? '/workspace/members' : null)
  const [userId, setUserId] = useState(0)
  const [level, setLevel] = useState('READ')
  const set = useWrite((b: { userId: number; accessLevel: string }) => api('PUT', `/accounts/${accountId}/permissions`, b))
  const remove = useWrite((u: number) => api('DELETE', `/accounts/${accountId}/permissions/${u}`))
  return (
    <section className="card">
      <h2 style={{ marginBottom: 12 }}>{t('accounts.permissions')}</h2>
      <ErrorBox error={set.error ?? remove.error} />
      {(perms.data ?? []).map((p) => (
        <div key={p.userId} className="alloc-row">
          <span className="grow">{p.name} <span className="muted small">{p.email}</span></span>
          {canManage ? (
            <select value={p.accessLevel} onChange={(e) => set.mutate({ userId: p.userId, accessLevel: e.target.value })} aria-label={t('accounts.level')}>
              <option value="READ">{t('access.READ')}</option><option value="WRITE">{t('access.WRITE')}</option>
            </select>
          ) : <span>{t(`access.${p.accessLevel}`)}</span>}
          {canManage && <IconButton icon="trash" label={t('app.delete')} danger onClick={() => remove.mutate(p.userId)} />}
        </div>
      ))}
      {canManage && members.data && (
        <form className="row" style={{ marginTop: 16, alignItems: 'end' }} onSubmit={(e) => { e.preventDefault(); if (userId) set.mutate({ userId, accessLevel: level }) }}>
          <Field label={t('accounts.user')}>
            <select value={userId || ''} onChange={(e) => setUserId(Number(e.target.value))}>
              <option value="">—</option>
              {members.data.filter((m) => m.role !== 'ADMIN').map((m) => <option key={m.userId} value={m.userId}>{m.name} · {t(`role.${m.role}`)}</option>)}
            </select>
          </Field>
          <Field label={t('accounts.level')}>
            <select value={level} onChange={(e) => setLevel(e.target.value)}><option value="READ">{t('access.READ')}</option><option value="WRITE">{t('access.WRITE')}</option></select>
          </Field>
          <Button icon="plus" style={{ flex: '0 0 auto' }}>{t('accounts.addPermission')}</Button>
        </form>
      )}
    </section>
  )
}
