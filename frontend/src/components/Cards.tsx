import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { api } from '../api/client'
import { useWrite } from '../api/hooks'
import type { Account, CardOverview, CardStatement } from '../api/types'
import { useApp } from '../lib/app'
import { num, today } from '../lib/format'
import { Button } from './Button'
import { AccountForm, CARD_TYPE } from './Forms'
import { ErrorBox, Modal } from './Ui'

/** The statements of a deferred debit card, with the debit of each one by the paying account. */
export function CardStatements({ card, write, onSetup }: { card: CardOverview; write: boolean; onSetup: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const record = useWrite((cutoff: string) => api('POST', `/accounts/${card.accountId}/card/debits`, { cutoff }))
  const day = today()
  const action = (s: CardStatement) => {
    if (num(s.remaining) <= 0) return <span className="muted">{t(num(s.total) > 0 ? 'card.debited' : 'card.nothing')}</span>
    // Recorded once the amount no longer moves, or the debit day has come.
    const ready = s.closed || s.debitDate <= day
    if (!ready) return <span className="muted">{t('card.running')}</span>
    if (!write || !card.settlementAccountId) return <span>{t('card.toRecord')}</span>
    return (
      <Button icon={s.bankOperationId ? 'check' : 'operations'} small disabled={record.isPending} onClick={() => record.mutate(s.cutoff)}
        title={t(s.bankOperationId ? 'card.linkHint' : 'card.recordHint', { account: card.settlementAccountName })}>
        {t(s.bankOperationId ? 'card.link' : 'card.record')}
      </Button>
    )
  }
  return (
    <section className="card flush">
      <div className="card-head">
        <h2>{t('card.statements')}</h2>
        {card.settlementAccountId
          ? <p className="small muted" style={{ margin: 0 }}>{t('card.paidByName')} <Link to={`/accounts/${card.settlementAccountId}`}>{card.settlementAccountName}</Link></p>
          : write && <Button icon="edit" small onClick={onSetup}>{t('card.choose')}</Button>}
      </div>
      <div style={{ padding: '0 20px' }}><ErrorBox error={record.error} /></div>
      {card.statements.length === 0 ? <div className="empty">{t('card.empty')}</div> : (
        <div className="table-scroll">
          <table className="data num">
            <thead><tr><th>{t('card.cutoff')}</th><th>{t('card.debitDate')}</th><th>{t('card.purchases')}</th><th>{t('card.status')}</th></tr></thead>
            <tbody>
              {card.statements.map((s) => (
                <tr key={s.cutoff}>
                  <td>{app.fmt.date(s.cutoff, 'short')}</td>
                  <td>{app.fmt.date(s.debitDate, 'short')}</td>
                  <td>{app.fmt.money(s.total, card.currency, 2)}{num(s.remaining) > 0 && num(s.remaining) !== num(s.total) && <span className="sub">{t('card.remaining', { amount: app.fmt.money(s.remaining, card.currency, 2) })}</span>}</td>
                  <td>{action(s)}{num(s.remaining) > 0 && s.bankOperationId && <span className="sub">{t('card.onAccount')}</span>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

/** On a current account: the cards it pays and what they will take from it. */
export function LinkedCards({ account, cards }: { account: Account; cards: CardOverview[] }) {
  const app = useApp()
  const { t } = useTranslation()
  const [adding, setAdding] = useState(false)
  const type = app.lists.ACCOUNT_TYPE?.find((v) => v.code === CARD_TYPE)
  // Offered on current accounts (type Cash), and listed wherever cards are already linked.
  const canAdd = app.permissions?.canCreateAccounts && !!type && !account.closed && account.accountTypeCode === 'CASH'
  if (cards.length === 0 && !canAdd) return null
  return (
    <section className="card">
      <div className="card-head">
        <h2>{t('card.cards')}</h2>
        {canAdd && <Button icon="plus" small onClick={() => setAdding(true)}>{t('card.add')}</Button>}
      </div>
      {cards.length === 0 && <p className="muted small" style={{ margin: 0 }}>{t('card.none')}</p>}
      {cards.map((c) => (
        <div key={c.accountId} className="alloc-row">
          <span className="grow"><Link to={`/accounts/${c.accountId}`}>{c.name}</Link>
            {c.nextDebitDate && <span className="muted small"> · {t('card.nextDebitLine', { amount: app.fmt.money(c.nextDebitAmount, c.currency, 2), date: app.fmt.date(c.nextDebitDate, 'short') })}</span>}</span>
          <span className="num">{app.fmt.money(c.toDebit, c.currency, 2)}</span>
        </div>
      ))}
      <Modal title={t('card.add')} open={adding} onClose={() => setAdding(false)}>
        {adding && <AccountForm preset={{ accountTypeId: type?.listValueId, settlementAccountId: account.accountId, institution: account.institution, holderId: account.holderId, currency: account.currency }}
          onDone={() => setAdding(false)} />}
      </Modal>
    </section>
  )
}
