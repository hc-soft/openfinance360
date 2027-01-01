import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useGet } from '../api/hooks'
import type { AccountWithFigures } from '../api/types'
import { AccountForm } from '../components/Forms'
import { PeriodBar, usePeriodLabel } from '../components/Layout'
import { ExportMenu } from '../components/OperationTools'
import { ErrorBox, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { tone } from '../lib/format'
import { Button } from '../components/Button'

export default function Accounts() {
  const app = useApp()
  const { t } = useTranslation()
  const nav = useNavigate()
  const period = usePeriodLabel()
  const [creating, setCreating] = useState(false)
  const [showClosed, setShowClosed] = useState(false)
  const q = useGet<AccountWithFigures[]>(`/accounts?period=${app.period === 'custom' ? 'ALL' : app.period}`)
  const rows = (q.data ?? []).filter((a) => showClosed || !a.account.closed)
  const groups = [...new Set(rows.map((r) => r.account.accountTypeId))]
  return (
    <>
      <header className="page-head">
        <h1>{t('accounts.title')}</h1>
        <PeriodBar>
          <ExportMenu />
          {app.permissions?.canCreateAccounts && <Button icon="plus" primary onClick={() => setCreating(true)}>{t('accounts.new')}</Button>}
        </PeriodBar>
      </header>
      <ErrorBox error={q.error} />
      {!q.data ? <Loading /> : rows.length === 0 ? (
        <div className="card empty">{t('accounts.empty')} {!app.permissions?.canCreateAccounts && t('accounts.onlyAdmin')}</div>
      ) : (
        <section className="card flush">
          <div className="table-scroll">
            <table className="data num">
              <thead>
                <tr><th>{t('accounts.name')}</th><th>{t('accounts.value')}</th><th>{t('accounts.netDeposits')}</th><th>{t('accounts.gain')}</th><th>{t('dash.gainPeriod', { period })}</th><th>{t('accounts.perf')}</th></tr>
              </thead>
              <tbody>
                {groups.map((g) => (
                  <GroupRows key={g} label={app.label(g)} rows={rows.filter((r) => r.account.accountTypeId === g)} onOpen={(id) => nav(`/accounts/${id}`)} />
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}
      <label className="check small muted"><input type="checkbox" checked={showClosed} onChange={(e) => setShowClosed(e.target.checked)} />{t('accounts.showClosed')}</label>
      <Modal title={t('accounts.new')} open={creating} onClose={() => setCreating(false)}>
        <AccountForm onDone={() => setCreating(false)} />
      </Modal>
    </>
  )
}

function GroupRows({ label, rows, onOpen }: { label: string; rows: AccountWithFigures[]; onOpen: (id: number) => void }) {
  const { fmt } = useApp()
  const { t } = useTranslation()
  return (
    <>
      <tr className="group-row"><td colSpan={6}>{label}</td></tr>
      {rows.map(({ account: a, figures: f }) => (
        <tr key={a.accountId} className="clickable" onClick={() => onOpen(a.accountId)}>
          <td className="name">
            <a href={`/accounts/${a.accountId}`} onClick={(e) => { e.preventDefault(); onOpen(a.accountId) }}>{a.name}</a>
            <span className="sub">{[a.institution, a.holderName].filter(Boolean).join(' · ')}{a.access === 'READ' ? ` · ${t('app.readOnly')}` : ''}</span>
          </td>
          <td style={{ fontWeight: 500 }}>{fmt.money(f.value, a.currency)}</td>
          <td className="muted">{fmt.money(f.netDeposits, a.currency)}</td>
          <td className={tone(f.totalGain)}>{fmt.signedMoney(f.totalGain, a.currency)}<span className="sub" title={t('dash.totalGainPctHint')}>{fmt.pct(f.totalGainPct)}</span></td>
          <td className={tone(f.periodGain?.gain)}>{fmt.signedMoney(f.periodGain?.gain, a.currency)}</td>
          <td className={tone(f.twr)}>{fmt.pct(f.twr)}</td>
        </tr>
      ))}
    </>
  )
}
