import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { AccountWithFigures, Asset, BankConnection, BankSyncStatus, ExternalAccount, Holder, Position, SyncResult, SyncRun, WoobField, WoobModule } from '../api/types'
import { useBankIdentity } from '../components/Forms'
import { Collapsible, Confirm, ErrorBox, Field, FormActions, Loading, Modal, Money } from '../components/Ui'
import { useApp } from '../lib/app'
import { historyFrom } from '../lib/format'
import { Button } from '../components/Button'
import { MoneyFileState, MoneyForm, MoneyPreview, MoneyTools } from '../components/MoneySync'

const statusTone: Record<string, string> = { OK: 'gain', TO_RENEW: 'loss', ERROR: 'loss', PENDING: 'muted', DISABLED: 'muted' }

/** Remembers in the browser that the bank accounts not synchronised are hidden. */
const HIDE_KEY = 'of360.bankHideUnsynced'
const isMoney = (c: BankConnection) => c.connector === 'MONEY'
/** An account of the Money file whose lines were never compared with the app: the first sync shows what it will add. */
const neverCompared = (a: ExternalAccount) => isSynced(a) && a.positionId != null && a.syncedUntil == null
const isSynced = (a: ExternalAccount) => a.accountId != null && !a.ignored

/** Bank connections through Woob, and the Microsoft Money file: login, codes asked by the bank, bank account to account links, sync and the import log. */
export default function BankConnections() {
  const app = useApp()
  const { t } = useTranslation()
  const status = useGet<BankSyncStatus>('/bank-sync/status')
  const connections = useGet<BankConnection[]>('/bank-sync/connections')
  const runs = useGet<SyncRun[]>('/bank-sync/runs?limit=20')
  const positions = useGet<Position[]>('/positions')
  const accounts = useGet<AccountWithFigures[]>('/accounts')
  const [adding, setAdding] = useState(false)
  const [editing, setEditing] = useState<BankConnection | null>(null)
  const [removing, setRemoving] = useState<BankConnection | null>(null)
  const [creating, setCreating] = useState<{ c: BankConnection; a: ExternalAccount } | null>(null)
  const [addingMoney, setAddingMoney] = useState(false)
  const [moneyFileError, setMoneyFileError] = useState<unknown>(null)
  const [previewing, setPreviewing] = useState<BankConnection | null>(null)
  const [hideUnsynced, setHideUnsyncedState] = useState(() => localStorage.getItem(HIDE_KEY) === '1')
  const setHideUnsynced = (v: boolean) => { localStorage.setItem(HIDE_KEY, v ? '1' : '0'); setHideUnsyncedState(v) }
  const [result, setResult] = useState<SyncResult | null>(null)
  const [moneyResult, setMoneyResult] = useState<SyncResult | null>(null)
  const sync = useWrite((v: { id: number; answers?: Record<string, string> }) => api<SyncResult>('POST', `/bank-sync/connections/${v.id}/sync`, { answers: v.answers ?? {} }),
    (r) => setResult(r.prompt ? null : r))
  const moneySync = useWrite((id: number) => api<SyncResult>('POST', `/money-sync/connections/${id}/sync`), (r) => { setPreviewing(null); setMoneyResult(r) })
  const link = useWrite((v: { id: number; accountId: number | null; positionId: number | null; ignored: boolean }) =>
    api('PUT', `/bank-sync/accounts/${v.id}`, { accountId: v.accountId, positionId: v.positionId, ignored: v.ignored }))
  const remove = useWrite((id: number) => api('DELETE', `/bank-sync/connections/${id}`), () => setRemoving(null))
  const reconcile = useWrite((id: number) => api('POST', `/bank-sync/accounts/${id}/reconcile`))
  const gap = (a: ExternalAccount) => (a.lastBalance != null && a.appBalance != null ? Number(a.lastBalance) - Number(a.appBalance) : 0)
  const positionName = (id: number | null) => {
    const p = positions.data?.find((x) => x.positionId === id)
    return p ? `${p.accountName} › ${p.assetCode}` : ''
  }
  const openAccounts = (accounts.data ?? []).map((x) => x.account).filter((x) => !x.closed || connections.data?.some((c) => c.accounts.some((a) => a.accountId === x.accountId)))
  const configured = status.data?.woobConfigured
  const identity = useBankIdentity()

  if (status.isLoading) return <Loading />
  return (
    <>
      <header className="page-head">
        <h1>{t('bank.title')}</h1>
        <div className="card-tools">
          {connections.data && !connections.data.some(isMoney) && <Button icon="link" onClick={() => setAddingMoney(true)}>{t('money.connect')}</Button>}
          {configured && <Button icon="link" primary onClick={() => setAdding(true)}>{t('bank.connect')}</Button>}
        </div>
      </header>
      <p className="muted">{t('bank.intro')}</p>
      {status.data && !configured && <div className="alert warn">{t('bank.notConfigured')}</div>}
      <ErrorBox error={moneyFileError ?? (previewing ? null : moneySync.error) ?? sync.error ?? link.error ?? remove.error ?? reconcile.error ?? connections.error} />
      {result && (
        <div className={`alert${result.errors.length ? ' warn' : ''}`} role="status" onClick={() => setResult(null)}>
          {t('bank.syncResult', { read: result.read, created: result.created, linked: result.linked })}{result.errors.length > 0 && ` · ${result.errors.join(' · ')}`}
        </div>
      )}
      {moneyResult && (
        <div className={`alert${moneyResult.errors.length ? ' warn' : ''}`} role="status" onClick={() => setMoneyResult(null)}>
          {[t('money.syncResult', { read: moneyResult.read, created: moneyResult.created, linked: moneyResult.linked }),
            moneyResult.changed > 0 && t('money.changed', { n: moneyResult.changed }), ...moneyResult.errors].filter(Boolean).join(' · ')}
        </div>
      )}
      {connections.data?.length === 0 && configured && <p className="muted">{t('bank.none')}</p>}
      {connections.data?.map((c) => {
        const unsynced = c.accounts.filter((a) => !isSynced(a)).length
        const shown = hideUnsynced ? c.accounts.filter(isSynced) : c.accounts
        return (
        <section key={c.bankConnectionId} className="card flush">
          <div className="card-head">
            <div>
              <h2>{c.name}</h2>
              <div className="small">
                <span className={statusTone[c.status]}>{t(`bank.status${c.status}`)}</span>
                <span className="muted"> · {c.lastSyncAt ? t('bank.lastSync', { date: app.fmt.date(c.lastSyncAt.slice(0, 10), 'short') }) : t('bank.neverSynced')}</span>
              </div>
              {isMoney(c) && <MoneyFileState connection={c} />}
              {c.lastError && <div className="small loss">{c.lastError}</div>}
            </div>
            <div className="card-tools">
              {unsynced > 0 && (
                <Button icon={hideUnsynced ? 'eye' : 'eyeOff'} small ghost aria-pressed={hideUnsynced} onClick={() => setHideUnsynced(!hideUnsynced)}>
                  {t(hideUnsynced ? 'bank.showUnsynced' : 'bank.hideUnsynced', { n: unsynced })}
                </Button>
              )}
              {isMoney(c) ? (
                <MoneyTools connection={c} busy={moneySync.isPending} canSync={c.accounts.some(isSynced)} onError={setMoneyFileError}
                  onSync={() => (c.accounts.some(neverCompared) ? setPreviewing(c) : moneySync.mutate(c.bankConnectionId))} />
              ) : (
                <Button icon="refresh" small disabled={sync.isPending} onClick={() => sync.mutate({ id: c.bankConnectionId })}>
                  {sync.isPending && sync.variables?.id === c.bankConnectionId ? t('bank.syncing') : t('bank.syncNow')}
                </Button>
              )}
              <Button icon={isMoney(c) ? 'edit' : 'key'} small ghost onClick={() => setEditing(c)}>{t(isMoney(c) ? 'money.settings' : 'bank.credentials')}</Button>
              <Button icon="trash" small ghost danger onClick={() => setRemoving(c)}>{t('bank.delete')}</Button>
            </div>
          </div>
          {c.status === 'PENDING' && c.prompt && (
            <PromptForm key={c.prompt.message} prompt={c.prompt} pending={sync.isPending} onAnswer={(answers) => sync.mutate({ id: c.bankConnectionId, answers })} />
          )}
          {c.status === 'TO_RENEW' && <div className="alert warn" style={{ margin: '0 1rem 1rem' }}>{t('bank.needsYou')}</div>}
          {shown.length > 0 && (
            <div className="table-scroll">
              <table className="data">
                <thead><tr><th className="left">{t('bank.account')}</th><th className="left">{t('bank.kind')}</th><th>{t('bank.bankBalance')}</th><th className="left">{t('bank.appAccount')}</th><th>{t('bank.ignore')}</th></tr></thead>
                <tbody>
                  {shown.map((a) => (
                    <tr key={a.externalAccountId} style={{ opacity: a.ignored ? 0.55 : 1 }}>
                      <td className="name">{a.label}{identity(a.identity).length > 0 && <span className="sub">{identity(a.identity).join(' · ')}</span>}</td>
                      <td className="left muted">{a.kind ? t(`bank.kind${a.kind}`, { defaultValue: a.kind }) : ''}</td>
                      <td className="num">
                        {a.lastBalance != null ? <Money v={a.lastBalance} currency={a.currency ?? undefined} /> : '—'}
                        {a.accountId != null && Math.abs(gap(a)) >= 0.01 && (
                          <div className={`small ${a.canReconcile ? 'loss' : 'muted'}`}>
                            {t('bank.appBalance')} <Money v={a.appBalance!} currency={a.currency ?? undefined} />
                            {a.canReconcile && <>{' '}<Button icon="balance" small ghost title={t('bank.reconcileHint')} disabled={reconcile.isPending} onClick={() => reconcile.mutate(a.externalAccountId)}>{t('bank.reconcile')}</Button></>}
                          </div>
                        )}
                      </td>
                      <td className="left">
                        <select aria-label={t('bank.appAccount')} value={a.accountId ?? ''} disabled={a.ignored || link.isPending}
                          onChange={(e) => link.mutate({ id: a.externalAccountId, accountId: e.target.value ? Number(e.target.value) : null, positionId: null, ignored: a.ignored })}>
                          <option value="">{t('bank.notLinked')}</option>
                          {openAccounts.map((x) => <option key={x.accountId} value={x.accountId}>{x.name} · {x.holderName}</option>)}
                        </select>
                        {a.accountId == null && !a.ignored && <Button icon="plus" small ghost onClick={() => setCreating({ c, a })}>{t('bank.createAccount')}</Button>}
                        {isSynced(a) && (
                          <RecordedOn account={a} positions={(positions.data ?? []).filter((p) => p.accountId === a.accountId)} disabled={link.isPending}
                            onChange={(positionId) => link.mutate({ id: a.externalAccountId, accountId: a.accountId!, positionId, ignored: a.ignored })} />
                        )}
                      </td>
                      <td><input type="checkbox" aria-label={t('bank.ignore')} checked={a.ignored} onChange={(e) => link.mutate({ id: a.externalAccountId, accountId: a.accountId ?? null, positionId: a.positionId ?? null, ignored: e.target.checked })} /></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
        )
      })}
      {(runs.data?.length ?? 0) > 0 && (
        <Collapsible id="bank-runs" storageKey="of360.bankRunsOpen" title={t('bank.runs')} defaultOpen>
          <div className="table-scroll">
          <table className="data num">
            <thead><tr><th>{t('app.date')}</th><th className="left">{t('bank.kind')}</th><th className="left">{t('bank.position')}</th><th>{t('bank.read')}</th><th>{t('bank.created')}</th><th>{t('bank.linked')}</th><th>{t('bank.skipped')}</th><th className="left" /></tr></thead>
            <tbody>
              {runs.data!.map((r) => (
                <tr key={r.syncRunId}>
                  <td>{app.fmt.date(r.startedAt.slice(0, 10), 'short')}</td>
                  <td className="left">{connections.data?.some((c) => isMoney(c) && c.bankConnectionId === r.bankConnectionId) ? 'Money' : t(`bank.runKind${r.kind}`)}</td>
                  <td className="left">{positionName(r.positionId)}{r.fileName && <span className="sub muted">{r.fileName}</span>}</td>
                  <td>{r.readCount}</td><td>{r.createdCount}</td><td>{r.linkedCount}</td><td>{r.skippedCount}</td>
                  <td className={`left small ${r.success ? 'muted' : 'loss'}`}>{r.message}</td>
                </tr>
              ))}
            </tbody>
          </table>
          </div>
        </Collapsible>
      )}
      <Modal title={t('bank.connect')} open={adding} onClose={() => setAdding(false)}>
        {adding && <ConnectForm onDone={() => setAdding(false)} />}
      </Modal>
      <Modal title={t('money.connect')} open={addingMoney} onClose={() => setAddingMoney(false)}>
        {addingMoney && <MoneyForm onDone={() => setAddingMoney(false)} />}
      </Modal>
      <Modal title={t('money.previewTitle')} open={!!previewing} wide onClose={() => setPreviewing(null)}>
        {previewing && <MoneyPreview connection={previewing} busy={moneySync.isPending} error={moneySync.error} onConfirm={() => moneySync.mutate(previewing.bankConnectionId)} />}
      </Modal>
      <Modal title={t(editing && isMoney(editing) ? 'money.settings' : 'bank.credentials')} open={!!editing} onClose={() => setEditing(null)}>
        {editing && isMoney(editing) && <MoneyForm connection={editing} onDone={() => setEditing(null)} />}
        {editing && !isMoney(editing) && <ConnectForm connection={editing} onDone={() => setEditing(null)} />}
      </Modal>
      <Modal title={t('bank.createAccount')} open={!!creating} onClose={() => setCreating(null)}>
        {creating && <CreateAccountForm connection={creating.c} account={creating.a} onDone={() => setCreating(null)} />}
      </Modal>
      {removing && <Confirm text={t('bank.confirmDelete', { name: removing.name })} onConfirm={() => remove.mutate(removing.bankConnectionId)} onClose={() => setRemoving(null)} />}
    </>
  )
}

/**
 * Where the transactions of a linked bank account go. Nothing to choose when the account comes down to one balance
 * position; otherwise only its balance is followed, unless a balance position (euro fund, cash) is chosen.
 */
function RecordedOn({ account, positions, disabled, onChange }: { account: ExternalAccount; positions: Position[]; disabled: boolean; onChange: (positionId: number | null) => void }) {
  const { t } = useTranslation()
  if (account.canReconcile) return null
  const choices = positions.filter((p) => p.positionId === account.positionId || (!p.closed && p.valuationMode === 'BALANCE'))
  if (choices.length === 0) return <div className="small muted">{t('bank.balanceOnly')}</div>
  return (
    <label className="small muted" style={{ display: 'flex', alignItems: 'center', gap: 6, marginTop: 6 }} title={t('bank.recordedOnHint')}>
      <span style={{ whiteSpace: 'nowrap' }}>{t('bank.recordedOn')}</span>
      <select value={account.positionId ?? ''} disabled={disabled} onChange={(e) => onChange(e.target.value ? Number(e.target.value) : null)}>
        <option value="">{t('bank.balanceOnly')}</option>
        {choices.map((p) => <option key={p.positionId} value={p.positionId}>{p.assetName}</option>)}
      </select>
    </label>
  )
}

/** What the bank asks for: a code received by SMS or e-mail, or a validation in its app. */
function PromptForm({ prompt, pending, onAnswer }: { prompt: { kind: string; message: string; fields: string[] }; pending: boolean; onAnswer: (a: Record<string, string>) => void }) {
  const { t } = useTranslation()
  const [values, setValues] = useState<Record<string, string>>({})
  if (prompt.kind === 'APP') {
    return (
      <div className="alert" style={{ margin: '0 1rem 1rem' }}>
        {prompt.message || t('bank.appValidation')}{' '}
        <Button icon="check" small primary disabled={pending} onClick={() => onAnswer({ resume: 'true' })}>{t('bank.validated')}</Button>
      </div>
    )
  }
  return (
    <form className="form" style={{ padding: '0 1rem 1rem' }} onSubmit={(e) => { e.preventDefault(); onAnswer(values) }}>
      <div className="row">
        {prompt.fields.map((f) => (
          <Field key={f} label={prompt.message || t('bank.code')}>
            <input autoFocus autoComplete="one-time-code" inputMode="numeric" value={values[f] ?? ''} onChange={(e) => setValues({ ...values, [f]: e.target.value.trim() })} required />
          </Field>
        ))}
      </div>
      <div className="form-actions"><Button icon="send" primary disabled={pending}>{t('bank.sendCode')}</Button></div>
    </form>
  )
}

/** A new connection (bank + login), or a new login for [connection]. Secret values are never shown back. */
function ConnectForm({ connection, onDone }: { connection?: BankConnection; onDone: () => void }) {
  const { t } = useTranslation()
  const modules = useGet<WoobModule[]>('/bank-sync/woob/modules')
  const [module, setModule] = useState(connection?.module ?? '')
  const [name, setName] = useState('')
  const [params, setParams] = useState<Record<string, string>>(connection?.fields ?? {})
  const create = useWrite((v: { module: string; name: string; params: Record<string, string> }) => api<SyncResult>('POST', '/bank-sync/connections', v), onDone)
  const update = useWrite((v: Record<string, string>) => api('PUT', `/bank-sync/connections/${connection!.bankConnectionId}/credentials`, { params: v }), onDone)
  const m = modules.data?.find((x) => x.name === module)
  const save = useWrite(async () => (connection ? update.mutateAsync(params) : create.mutateAsync({ module, name, params })))
  const input = (f: WoobField) => {
    const v = params[f.name] ?? ''
    const set = (x: string) => setParams({ ...params, [f.name]: x })
    if (f.choices) {
      return (
        <select value={v} onChange={(e) => set(e.target.value)} required>
          <option value="" />
          {f.choices.map((c) => <option key={c.value} value={c.value}>{c.label}</option>)}
        </select>
      )
    }
    const required = !connection && (f.required || f.name === 'login' || f.name === 'password')
    return <input type={f.secret ? 'password' : 'text'} autoComplete="off" value={v} required={required} placeholder={connection ? t('bank.keepValue') : undefined} onChange={(e) => set(e.target.value)} />
  }
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={modules.error ?? create.error ?? update.error} />
      {!connection && (
        <div className="row">
          <Field label={t('bank.bank')}>
            <select value={module} onChange={(e) => { setModule(e.target.value); setParams({}) }} required>
              <option value="" />
              {modules.data?.map((x) => <option key={x.name} value={x.name}>{x.label}</option>)}
            </select>
          </Field>
          <Field label={t('bank.connectionName')}><input value={name} placeholder={m?.label} onChange={(e) => setName(e.target.value)} /></Field>
        </div>
      )}
      {m?.fields.map((f) => <Field key={f.name} label={f.label}>{input(f)}</Field>)}
      <p className="small muted">{t('bank.credentialsHint')}</p>
      <FormActions busy={save.isPending} disabled={!m} label={save.isPending ? t('bank.signingIn') : connection ? undefined : t('bank.continue')} />
    </form>
  )
}

/** Bank account types whose account usually holds several positions, added by hand afterwards. */
const SEVERAL_POSITIONS = ['LIFE_INSURANCE', 'CAPITALISATION', 'PEA', 'MARKET', 'PEE', 'PERCO', 'RSP', 'PER', 'PERP', 'MADELIN', 'ARTICLE_83']
const NO_ASSET = -1

/** Creates the app's account and its asset (or reuses an asset, e.g. the shared Livret A) for a bank account, then links them. */
function CreateAccountForm({ connection, account, onDone }: { connection: BankConnection; account: ExternalAccount; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const holders = useGet<Holder[]>('/workspace/holders')
  const assets = useGet<Asset[]>('/assets')
  const byCode = (type: string, code: string) => app.lists[type]?.find((v) => v.code === code)?.listValueId ?? app.lists[type]?.[0]?.listValueId ?? 0
  const [form, setForm] = useState({
    name: account.label ?? '', holderId: 0, accountTypeId: byCode('ACCOUNT_TYPE', account.suggestedAccountType),
    assetId: SEVERAL_POSITIONS.includes(account.kind ?? '') ? NO_ASSET : 0, assetClassId: byCode('ASSET_CLASS', account.suggestedAssetClass),
  })
  const holderId = form.holderId || holders.data?.[0]?.holderId || 0
  const [history, setHistory] = useState<string>(isMoney(connection) ? 'ALL' : '3')
  const [historyDate, setHistoryDate] = useState('')
  const identity = useBankIdentity()(account.identity)
  const create = useWrite(() => api('POST', `/bank-sync/accounts/${account.externalAccountId}/create`, {
    name: form.name, holderId, accountTypeId: form.accountTypeId, institution: isMoney(connection) ? null : connection.name,
    assetId: form.assetId > 0 ? form.assetId : null, assetClassId: form.assetId ? null : form.assetClassId, withoutAsset: form.assetId === NO_ASSET,
    historyFrom: historyFrom(history, historyDate),
  }), onDone)
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); create.mutate(undefined) }}>
      <ErrorBox error={create.error} />
      <p className="small muted" style={{ margin: 0 }}>{[account.label, ...identity].filter(Boolean).join(' · ')}</p>
      <Field label={t('accounts.name')}><input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required /></Field>
      <div className="row">
        <Field label={t('bank.holder')}>
          <select value={holderId} onChange={(e) => setForm({ ...form, holderId: Number(e.target.value) })}>
            {holders.data?.map((h) => <option key={h.holderId} value={h.holderId}>{h.name}</option>)}
          </select>
        </Field>
        <Field label={t('bank.accountType')}>
          <select value={form.accountTypeId} onChange={(e) => setForm({ ...form, accountTypeId: Number(e.target.value) })}>
            {(app.lists.ACCOUNT_TYPE ?? []).filter((v) => v.active).map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
          </select>
        </Field>
      </div>
      <div className="row">
        <Field label={t('bank.asset')} hint={t('bank.assetHint')}>
          <select value={form.assetId} onChange={(e) => setForm({ ...form, assetId: Number(e.target.value) })}>
            <option value={NO_ASSET}>{t('bank.noAsset')}</option>
            <option value={0}>{t('bank.newAsset')}</option>
            {assets.data?.map((a) => <option key={a.assetId} value={a.assetId}>{a.code} · {a.name}</option>)}
          </select>
        </Field>
        {!form.assetId && (
          <Field label={t('bank.assetClass')}>
            <select value={form.assetClassId} onChange={(e) => setForm({ ...form, assetClassId: Number(e.target.value) })}>
              {(app.lists.ASSET_CLASS ?? []).filter((v) => v.active).map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
            </select>
          </Field>
        )}
      </div>
      <div className="row">
        <Field label={t('bank.history')} hint={t('bank.historyHint')}>
          <select value={history} onChange={(e) => setHistory(e.target.value)}>
            {['1', '3', '6', '12', '24', '60'].map((m) => <option key={m} value={m}>{t('bank.historyMonths', { count: Number(m) })}</option>)}
            <option value="ALL">{t('bank.historyAll')}</option>
            <option value="DATE">{t('bank.historyFrom')}</option>
          </select>
        </Field>
        {history === 'DATE' && <Field label={t('app.date')}><input type="date" required value={historyDate} onChange={(e) => setHistoryDate(e.target.value)} /></Field>}
      </div>
      <FormActions busy={create.isPending} disabled={!holderId} label={t('bank.createAccount')} />
    </form>
  )
}
