import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api, ApiError } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Account, AccountBankDetails, BankDetails } from '../api/types'
import { copyText, formatIban, frenchRib } from '../lib/iban'
import { Button } from './Button'
import { ErrorBox, Field, FormActions, Loading } from './Ui'

/** Bank details (RIB) of an account, to copy; typed by hand when the bank does not give them. Shown in a dialog. */
export function BankDetailsPanel({ account }: { account: Account }) {
  const { t } = useTranslation()
  const [editing, setEditing] = useState(false)
  const q = useGet<AccountBankDetails>(`/accounts/${account.accountId}/bank-details`)
  if (q.error) return <ErrorBox error={q.error} />
  if (!q.data) return <Loading />
  if (editing) return <BankDetailsForm accountId={account.accountId} current={q.data} onDone={() => setEditing(false)} />
  const { details } = q.data
  return (
    <div className="form">
      {details.length === 0 && <p style={{ margin: 0 }}>{t('rib.none')}</p>}
      {details.map((d) => <Details key={d.iban} details={d} institution={account.institution} />)}
      {details.length > 0 && !q.data.bic && <p className="small muted" style={{ margin: 0 }}>{t('rib.bicMissing')}</p>}
      <div><Button icon="edit" type="button" onClick={() => setEditing(true)}>{details.length ? t('rib.edit') : t('rib.enter')}</Button></div>
    </div>
  )
}

function Details({ details: d, institution }: { details: BankDetails; institution: string | null }) {
  const { t } = useTranslation()
  const [copied, setCopied] = useState<{ what: string; ok: boolean } | null>(null)
  const iban = formatIban(d.iban)
  const rib = frenchRib(d.iban)
  const lines: [string, string | null][] = [[t('rib.holder'), d.holder], [t('rib.bank'), institution], ['IBAN', iban], ['BIC', d.bic]]
  const copy = async (what: string, text: string) => setCopied({ what, ok: await copyText(text) })
  const done = (what: string) => copied?.what === what && copied.ok
  const label = (what: string, text: string) => (done(what) ? t('rib.copied') : text)
  const icon = (what: string) => (done(what) ? 'check' : 'copy')
  return (
    <section className="rib" aria-label={d.label ?? t('rib.title')}>
      {d.label && <p className="small muted">{d.label}</p>}
      <dl>
        {lines.map(([k, v]) => v && (
          <div key={k}>
            <dt>{k}</dt>
            <dd className={k === 'IBAN' ? 'num iban' : undefined}>{v}</dd>
            {(k === 'IBAN' || k === 'BIC') && (
              <Button icon={icon(k)} type="button" small aria-label={t('rib.copyItem', { item: k })} onClick={() => copy(k, k === 'IBAN' ? d.iban : v)}>{label(k, t('rib.copy'))}</Button>
            )}
          </div>
        ))}
      </dl>
      {rib && (
        <table className="num">
          <thead><tr><th>{t('rib.bankCode')}</th><th>{t('rib.branchCode')}</th><th>{t('rib.accountNumber')}</th><th>{t('rib.key')}</th></tr></thead>
          <tbody><tr><td>{rib.bank}</td><td>{rib.branch}</td><td>{rib.account}</td><td>{rib.key}</td></tr></tbody>
        </table>
      )}
      <div className="toolbar">
        <Button icon={icon('all')} type="button" primary onClick={() => copy('all', lines.filter(([, v]) => v).map(([k, v]) => `${k}: ${v}`).join('\n'))}>{label('all', t('rib.copyAll'))}</Button>
        <span className="small muted">{t(`rib.source_${d.source}`)}</span>
      </div>
      <p role="status" className={copied && !copied.ok ? 'small loss' : 'sr-only'}>{copied && (copied.ok ? t('rib.copied') : t('rib.copyFailed'))}</p>
    </section>
  )
}

function BankDetailsForm({ accountId, current, onDone }: { accountId: number; current: AccountBankDetails; onDone: () => void }) {
  const { t } = useTranslation()
  const [iban, setIban] = useState(current.iban ? formatIban(current.iban) : '')
  const [bic, setBic] = useState(current.bic ?? '')
  const save = useWrite(() => api('PUT', `/accounts/${accountId}/bank-details`, { iban, bic }), onDone)
  const code = save.error instanceof ApiError ? save.error.code : undefined
  const invalidIban = code === 'invalid_iban'
  const invalidBic = code === 'invalid_bic'
  // Without an IBAN typed by hand, the one shown is the bank's.
  const fromBank = current.iban ? undefined : current.details[0]?.iban
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      {!invalidIban && !invalidBic && <ErrorBox error={save.error} />}
      <Field label="IBAN" hint={fromBank ? t('rib.ibanFromBankHint') : undefined} error={invalidIban ? t('rib.invalidIban') : undefined}>
        <input data-autofocus autoComplete="off" spellCheck={false} maxLength={50} value={iban} placeholder={fromBank && formatIban(fromBank)} onChange={(e) => setIban(e.target.value)} />
      </Field>
      <Field label="BIC" error={invalidBic ? t('rib.invalidBic') : undefined}>
        <input autoComplete="off" spellCheck={false} maxLength={14} value={bic} onChange={(e) => setBic(e.target.value)} />
      </Field>
      <FormActions busy={save.isPending} />
    </form>
  )
}
