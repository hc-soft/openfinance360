import { useMemo, useRef, useState, type KeyboardEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { ApiError, api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Account, AccountWithFigures, Asset, AssetType, BankAccountIdentity, Currency, Dec, Holder, LinkedBankAccount, Member, Operation, Position, PositionDetail, TrendMode } from '../api/types'
import { useApp } from '../lib/app'
import { num, today } from '../lib/format'
import type { Spread } from '../lib/spread'
import { TREND_MODES } from '../lib/trend'
import { AmountInput } from './AmountInput'
import { ErrorBox, Field, FormActions, InOut } from './Ui'
import { emptySpread, FeeSpread, useSpread } from './FeeSpread'
import { SplitEditor, splitLines, splitsBody, type SplitLine } from './CategorySplits'
import { Button } from './Button'

/** Active categories (TAG_DIMENSION) and their active values (TAG), in list order. */
export function useCategories() {
  const app = useApp()
  return useMemo(() => {
    const tags = (app.lists.TAG ?? []).filter((v) => v.active && v.parentId != null)
    return (app.lists.TAG_DIMENSION ?? []).filter((d) => d.active)
      .map((d) => ({ dimension: d, values: tags.filter((v) => v.parentId === d.listValueId) }))
      .filter((c) => c.values.length > 0)
  }, [app.lists])
}

/**
 * One select per category. `value` holds the chosen tag ids (one per category at most).
 * With `inherited` (the asset's values), an empty choice shows the value the position inherits.
 */
export function CategoryFields({ value, onChange, inherited }: { value: number[]; onChange: (v: number[]) => void; inherited?: number[] }) {
  const app = useApp()
  const { t } = useTranslation()
  const cats = useCategories()
  if (cats.length === 0) return null
  return (
    <div className="row">
      {cats.map(({ dimension, values }) => {
        const ids = values.map((v) => v.listValueId)
        const current = value.find((id) => ids.includes(id))
        const fromAsset = inherited?.find((id) => ids.includes(id))
        return (
          <Field key={dimension.listValueId} label={app.label(dimension)}>
            <select value={current ?? ''} onChange={(e) => {
              const rest = value.filter((id) => !ids.includes(id))
              onChange(e.target.value ? [...rest, Number(e.target.value)] : rest)
            }}>
              <option value="">{inherited ? t('categories.inherit', { value: fromAsset ? app.label(fromAsset) : '—' }) : '—'}</option>
              {values.map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
            </select>
          </Field>
        )
      })}
    </div>
  )
}

export function CurrencySelect({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const { t } = useTranslation()
  const cur = useGet<Currency[]>('/currencies')
  return (
    <Field label={t('accounts.currency')}>
      <select value={value} onChange={(e) => onChange(e.target.value)}>
        {(cur.data ?? []).filter((c) => c.active || c.code === value).map((c) => <option key={c.code} value={c.code}>{c.code} {c.symbol}</option>)}
      </select>
    </Field>
  )
}

// ------------------------------------------------------------------ account
/** Account type of deferred debit cards. */
export const CARD_TYPE = 'DEFERRED_CARD'

/** A day of the month; 31 stands for the last one. */
function DaySelect({ label, value, onChange }: { label: string; value: number; onChange: (d: number) => void }) {
  const { t } = useTranslation()
  return (
    <Field label={label}>
      <select value={value} onChange={(e) => onChange(Number(e.target.value))}>
        {Array.from({ length: 30 }, (_, i) => <option key={i + 1} value={i + 1}>{i + 1}</option>)}
        <option value={31}>{t('card.lastDay')}</option>
      </select>
    </Field>
  )
}

/** Trend line of the charts; with [inherited] (an account, an asset), the workspace's setting is the first choice. */
export function TrendSelect({ value, onChange, hint, inherited = false }: { value: TrendMode | null; onChange: (m: TrendMode | null) => void; hint: string; inherited?: boolean }) {
  const app = useApp()
  const { t } = useTranslation()
  return (
    <Field label={t('trend.label')} hint={hint}>
      <select value={value ?? ''} onChange={(e) => onChange((e.target.value || null) as TrendMode | null)}>
        {inherited && <option value="">{t('trend.inherited', { mode: t(`trend.modes.${app.workspace?.trendMode ?? 'LONG'}`) })}</option>}
        {TREND_MODES.map((m) => <option key={m} value={m}>{t(`trend.modes.${m}`)}</option>)}
      </select>
    </Field>
  )
}

export function AccountForm({ account, preset, onDone }: { account?: Account; preset?: Partial<Account>; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const holders = useGet<Holder[]>('/workspace/holders')
  const members = useGet<Member[]>(app.permissions?.role === 'ADMIN' ? '/workspace/members' : null)
  const [f, setF] = useState({
    name: account?.name ?? '', holderId: account?.holderId ?? 0, institution: account?.institution ?? preset?.institution ?? '',
    accountTypeId: account?.accountTypeId ?? preset?.accountTypeId ?? app.lists.ACCOUNT_TYPE?.[0]?.listValueId ?? 0,
    currency: account?.currency ?? preset?.currency ?? app.workspace?.defaultCurrency ?? 'EUR', openingDate: account?.openingDate ?? '',
    settlementAccountId: account?.settlementAccountId ?? preset?.settlementAccountId ?? null,
    cardCutoffDay: account?.cardCutoffDay ?? 31, cardDebitDay: account?.cardDebitDay ?? 31,
    closed: account?.closed ?? false, comment: account?.comment ?? '',
    managementFee: account?.managementFeeRate == null ? '' : String(+(num(account.managementFeeRate) * 100).toFixed(4)),
    trendMode: account?.trendMode ?? null,
  })
  const [owner, setOwner] = useState<string>(account ? `h${account.holderId}` : preset?.holderId ? `h${preset.holderId}` : `u${app.me.userId}`)
  const save = useWrite(() => {
    const { managementFee, ...rest } = f
    const body = {
      ...rest, openingDate: f.openingDate || null,
      managementFeeRate: managementFee === '' ? null : Number(managementFee) / 100,
      holderId: owner.startsWith('h') ? Number(owner.slice(1)) : null,
      ownerUserId: owner.startsWith('u') ? Number(owner.slice(1)) : null,
    }
    return account ? api('PUT', `/accounts/${account.accountId}`, body) : api('POST', '/accounts', body)
  }, onDone)
  const isCard = app.lists.ACCOUNT_TYPE?.find((v) => v.listValueId === f.accountTypeId)?.code === CARD_TYPE
  const accounts = useGet<AccountWithFigures[]>(isCard ? '/accounts' : null)
  const paying = (accounts.data ?? []).map((a) => a.account)
    .filter((a) => a.accountTypeCode !== CARD_TYPE && a.currency === f.currency && a.accountId !== account?.accountId && (!a.closed || a.accountId === f.settlementAccountId))
  const userHolders = new Set((holders.data ?? []).filter((h) => h.userId).map((h) => h.userId))
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      <Field label={t('accounts.name')}><input required value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
      <div className="row">
        <Field label={t('accounts.type')}>
          <select value={f.accountTypeId} onChange={(e) => setF({ ...f, accountTypeId: Number(e.target.value) })}>
            {(app.lists.ACCOUNT_TYPE ?? []).filter((v) => v.active).map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
          </select>
        </Field>
        <Field label={t('accounts.holder')}>
          <select value={owner} onChange={(e) => setOwner(e.target.value)} disabled={app.permissions?.role !== 'ADMIN'}>
            <optgroup label={t('accounts.ownerHolders')}>
              {(holders.data ?? []).map((h) => <option key={h.holderId} value={`h${h.holderId}`}>{h.name}</option>)}
            </optgroup>
            {members.data && (
              <optgroup label={t('accounts.ownerUsers')}>
                {members.data.filter((m) => !userHolders.has(m.userId)).map((m) => <option key={m.userId} value={`u${m.userId}`}>{m.name}</option>)}
              </optgroup>
            )}
            {!account && !userHolders.has(app.me.userId) && !members.data && <option value={`u${app.me.userId}`}>{app.me.name}</option>}
          </select>
        </Field>
      </div>
      <div className="row">
        <Field label={t('accounts.institution')}><input value={f.institution} onChange={(e) => setF({ ...f, institution: e.target.value })} /></Field>
        <CurrencySelect value={f.currency} onChange={(currency) => setF({ ...f, currency })} />
      </div>
      <div className="row">
        <Field label={t('accounts.openingDate')}><input type="date" value={f.openingDate} onChange={(e) => setF({ ...f, openingDate: e.target.value })} /></Field>
        <label className="check" style={{ alignSelf: 'end', minHeight: 40 }}><input type="checkbox" checked={f.closed} onChange={(e) => setF({ ...f, closed: e.target.checked })} />{t('accounts.closed')}</label>
      </div>
      {isCard && <>
        <Field label={t('card.paidBy')} hint={t('card.paidByHint')}>
          <select required value={f.settlementAccountId ?? ''} onChange={(e) => setF({ ...f, settlementAccountId: e.target.value ? Number(e.target.value) : null })}>
            <option value="">—</option>
            {paying.map((a) => <option key={a.accountId} value={a.accountId}>{a.name}{a.institution ? ` · ${a.institution}` : ''}</option>)}
          </select>
        </Field>
        <div className="row">
          <DaySelect label={t('card.cutoffDay')} value={f.cardCutoffDay} onChange={(cardCutoffDay) => setF({ ...f, cardCutoffDay })} />
          <DaySelect label={t('card.debitDay')} value={f.cardDebitDay} onChange={(cardDebitDay) => setF({ ...f, cardDebitDay })} />
        </div>
      </>}
      {!isCard && <Field label={t('accounts.managementFee')} hint={t('accounts.managementFeeHint')}>
        <input type="number" step="any" min={0} max={20} value={f.managementFee} placeholder="0"
          onChange={(e) => setF({ ...f, managementFee: e.target.value })} />
      </Field>}
      <TrendSelect inherited value={f.trendMode} onChange={(trendMode) => setF({ ...f, trendMode })} hint={t('trend.accountHint')} />
      <Field label={t('app.comment')}><textarea value={f.comment} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
      {account && <BankIdentityFields accountId={account.accountId} />}
      <FormActions busy={save.isPending} />
    </form>
  )
}

/** The parts that tell a bank account apart, as the bank gives them: IBAN (masked), number, holders, opening date. */
export function useBankIdentity() {
  const app = useApp()
  const { t } = useTranslation()
  return (i: BankAccountIdentity): string[] => [
    i.iban && `${t('bank.iban')} ${i.iban}`,
    i.number && i.number !== i.iban && `${t('bank.number')} ${i.number}`,
    i.owner && t('accounts.holderLabel', { name: i.owner }),
    i.ownership && i.ownership !== 'owner' && t(`bank.ownership_${i.ownership}`, { defaultValue: i.ownership }),
    i.openingDate && t('accounts.openedOn', { date: app.fmt.date(i.openingDate, 'short') }),
  ].filter((x): x is string => !!x)
}

/** One line under the account's name: which bank account it follows. */
export function BankIdentityLine({ account: b }: { account: LinkedBankAccount }) {
  const { t } = useTranslation()
  const identity = useBankIdentity()
  return <>{[t('bank.syncedWith', { name: b.connectionName }), b.label, ...identity(b.identity)].filter(Boolean).join(' · ')}</>
}

/** Read-only: the bank accounts this account follows, to check which one it is. */
function BankIdentityFields({ accountId }: { accountId: number }) {
  const app = useApp()
  const { t } = useTranslation()
  const linked = useGet<LinkedBankAccount[]>(`/bank-sync/linked?accountId=${accountId}`)
  if (!linked.data?.length) return null
  const ro = (label: string, v: string | null | undefined) => v ? <Field label={label}><input readOnly value={v} /></Field> : null
  return (
    <fieldset className="form readonly">
      <legend className="small muted">{t('bank.identityTitle')}</legend>
      {linked.data.map((b) => (
        <div key={b.externalAccountId} className="form">
          <div className="row">
            {ro(t('bank.bank'), b.connectionName)}
            {ro(t('bank.account'), b.label)}
          </div>
          <div className="row">
            {ro(t('bank.iban'), b.identity.iban)}
            {ro(t('bank.number'), b.identity.number)}
          </div>
          <div className="row">
            {ro(t('accounts.holder'), b.identity.owner)}
            {ro(t('accounts.openingDate'), b.identity.openingDate && app.fmt.date(b.identity.openingDate, 'short'))}
          </div>
          <p className="small muted" style={{ margin: 0 }}>
            {b.lastBalance != null && `${t('bank.bankBalance')} ${app.fmt.money(b.lastBalance)}${b.lastBalanceDate ? ` (${app.fmt.date(b.lastBalanceDate, 'short')})` : ''}`}
            {b.syncedUntil && ` · ${t('bank.lastSync', { date: app.fmt.date(b.syncedUntil, 'short') })}`}
          </p>
        </div>
      ))}
    </fieldset>
  )
}

// ------------------------------------------------------------------ asset
export function AssetFields({ value, onChange }: { value: AssetDraft; onChange: (a: AssetDraft) => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const cls = app.lists.ASSET_CLASS?.find((c) => c.listValueId === value.assetClassId)
  const mode = value.valuationMode ?? (cls?.attributes.valuation_mode as string) ?? 'BALANCE'
  const set = (p: Partial<AssetDraft>) => onChange({ ...value, ...p })
  const types = useGet<AssetType[]>('/asset-types')
  return (
    <>
      <div className="row">
        <Field label={t('assets.name')}><input required value={value.name} onChange={(e) => set({ name: e.target.value })} /></Field>
        <Field label={t('assets.code')}><input required value={value.code} onChange={(e) => set({ code: e.target.value })} /></Field>
      </div>
      <div className="row">
        <Field label={t('assets.class')}>
          <select value={value.assetClassId} onChange={(e) => {
            const c = app.lists.ASSET_CLASS?.find((x) => x.listValueId === Number(e.target.value))
            const m = (c?.attributes.valuation_mode as string) ?? 'BALANCE'
            set({ assetClassId: Number(e.target.value), valuationMode: m, interestMethod: m === 'MARKET_PRICE' ? 'NONE' : value.interestMethod })
          }}>
            {(app.lists.ASSET_CLASS ?? []).filter((v) => v.active).map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
          </select>
        </Field>
        <Field label={t('assets.valuationMode')}>
          <select value={mode} onChange={(e) => set({ valuationMode: e.target.value, interestMethod: e.target.value === 'MARKET_PRICE' ? 'NONE' : value.interestMethod })}>
            <option value="MARKET_PRICE">{t('assets.MARKET_PRICE')}</option>
            <option value="BALANCE">{t('assets.BALANCE')}</option>
          </select>
        </Field>
      </div>
      <div className="row">
        <Field label={t('assets.isin')}><input value={value.isin ?? ''} maxLength={12} onChange={(e) => set({ isin: e.target.value })} /></Field>
        <CurrencySelect value={value.currency ?? app.workspace?.defaultCurrency ?? 'EUR'} onChange={(currency) => set({ currency })} />
      </div>
      {mode === 'MARKET_PRICE' ? (
        <div className="row">
          <Field label={t('assets.priceSource')}>
            <select value={value.priceSource} onChange={(e) => set({ priceSource: e.target.value })}>
              <option value="MANUAL">{t('assets.MANUAL')}</option><option value="YAHOO">{t('assets.YAHOO')}</option>
            </select>
          </Field>
          <Field label={t('assets.priceKey')} hint="MWRD.PA, SUSW.AS, SCPI-EFIMMO…"><input value={value.priceKey ?? ''} required={value.priceSource !== 'MANUAL'} onChange={(e) => set({ priceKey: e.target.value })} /></Field>
        </div>
      ) : (
        <div className="row">
          <Field label={t('assets.interestMethod')}>
            <select value={value.interestMethod} onChange={(e) => set({ interestMethod: e.target.value })}>
              {['NONE', 'DAILY', 'FORTNIGHT'].map((m) => <option key={m} value={m}>{t(`assets.${m}`)}</option>)}
            </select>
          </Field>
          <Field label={t('assets.capitalisation')}>
            <select value={value.capitalisation} onChange={(e) => set({ capitalisation: e.target.value })}>
              <option value="YEAR_END">{t('assets.YEAR_END')}</option><option value="ANNIVERSARY">{t('assets.ANNIVERSARY')}</option>
            </select>
          </Field>
        </div>
      )}
      {mode === 'MARKET_PRICE' && (
        <div className="row">
          <Field label={t('assets.ongoingCharges')} hint={t('assets.ongoingChargesHint')}>
            <input type="number" step="any" min={0} max={20} placeholder="0"
              value={value.ongoingChargesRate == null ? '' : +(num(value.ongoingChargesRate) * 100).toFixed(4)}
              onChange={(e) => set({ ongoingChargesRate: e.target.value === '' ? null : Number(e.target.value) / 100 })} />
          </Field>
        </div>
      )}
      {mode !== 'MARKET_PRICE' && value.interestMethod !== 'NONE' && (
        <div className="row">
          <Field label={t('assets.socialCharges')} hint={t('assets.socialChargesHint')}>
            <input type="number" step="any" min={0} max={100}
              value={value.socialChargesRate == null ? '' : +(num(value.socialChargesRate) * 100).toFixed(4)}
              placeholder={t('assets.socialChargesDefault', { rate: app.fmt.number(num(app.workspace?.socialChargesRate ?? 0.172) * 100, 1) + ' %' })}
              onChange={(e) => set({ socialChargesRate: e.target.value === '' ? null : Number(e.target.value) / 100 })} />
          </Field>
        </div>
      )}
      <div className="row">
        <Field label={t('assets.family')}>
          <select value={value.familyId ?? ''} onChange={(e) => set({ familyId: e.target.value ? Number(e.target.value) : null })}>
            <option value="">—</option>
            {(app.lists.FAMILY ?? []).map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
          </select>
        </Field>
        <Field label={t('assets.tags')}><input value={value.tags.join(', ')} onChange={(e) => set({ tags: e.target.value.split(',').map((s) => s.trim()).filter(Boolean) })} /></Field>
      </div>
      <Field label={t('assetTypes.type')} hint={t('assetTypes.fieldHint')}>
        <select value={value.assetTypeId ?? ''} onChange={(e) => set({ assetTypeId: e.target.value ? Number(e.target.value) : null })}>
          <option value="">{t('assetTypes.none')}</option>
          {(types.data ?? []).filter((x) => x.assetClassId === value.assetClassId || x.assetTypeId === value.assetTypeId)
            .map((x) => <option key={x.assetTypeId} value={x.assetTypeId}>{x.name}</option>)}
        </select>
      </Field>
      <CategoryFields value={value.categoryTagIds ?? []} onChange={(categoryTagIds) => set({ categoryTagIds })} />
      <TrendSelect inherited value={value.trendMode ?? null} onChange={(trendMode) => set({ trendMode })} hint={t('trend.assetHint')} />
      <Field label={t('assets.url')}><input type="url" value={value.url ?? ''} onChange={(e) => set({ url: e.target.value })} /></Field>
    </>
  )
}

export interface AssetDraft {
  name: string; code: string; isin?: string | null; priceKey?: string | null; assetClassId: number; valuationMode?: string
  priceSource: string; currency?: string; familyId?: number | null; tags: string[]; url?: string | null
  interestMethod: string; capitalisation: string; categoryTagIds?: number[]
  socialChargesRate?: Dec | null
  ongoingChargesRate?: Dec | null
  assetTypeId?: number | null
  trendMode?: TrendMode | null
}

export function assetDraft(a?: Asset, defaultClass?: number): AssetDraft {
  return a ? { ...a } : { name: '', code: '', assetClassId: defaultClass ?? 0, priceSource: 'MANUAL', tags: [], interestMethod: 'NONE', capitalisation: 'YEAR_END', categoryTagIds: [] }
}

export function AssetForm({ asset, onDone }: { asset?: Asset; onDone: () => void }) {
  const app = useApp()
  const [d, setD] = useState(assetDraft(asset, app.lists.ASSET_CLASS?.[0]?.listValueId))
  const save = useWrite(() => (asset ? api('PUT', `/assets/${asset.assetId}`, d) : api('POST', '/assets', d)), onDone)
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      <AssetFields value={d} onChange={setD} />
      <FormActions busy={save.isPending} />
    </form>
  )
}

// ------------------------------------------------------------------ position
export function PositionForm({ accountId, position, onDone }: { accountId: number; position?: Position; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const assets = useGet<Asset[]>('/assets')
  const others = useGet<Position[]>('/positions')
  const [mode, setMode] = useState<'pick' | 'new'>('pick')
  const [assetId, setAssetId] = useState<number>(position?.assetId ?? 0)
  const [draft, setDraft] = useState(assetDraft(undefined, app.lists.ASSET_CLASS?.[0]?.listValueId))
  const [p, setP] = useState({
    interestMethod: position?.interestMethodOverride ?? '', incomeDestinationPositionId: position?.incomeDestinationPositionId ?? 0, closed: position?.closed ?? false,
    categoryOverrideIds: position?.categoryOverrideIds ?? [],
  })
  const assetOf = (assets.data ?? []).find((a) => a.assetId === (position?.assetId ?? assetId))
  const save = useWrite(() => {
    const body = {
      assetId: position ? undefined : mode === 'pick' ? assetId : undefined,
      newAsset: !position && mode === 'new' ? draft : undefined,
      interestMethod: p.interestMethod || null,
      incomeDestinationPositionId: p.incomeDestinationPositionId || null,
      closed: p.closed,
      categoryOverrideIds: p.categoryOverrideIds,
    }
    return position ? api('PUT', `/positions/${position.positionId}`, body) : api('POST', `/accounts/${accountId}/positions`, body)
  }, onDone)
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      {!position && (
        <>
          <div role="group" className="segmented" aria-label={t('positions.new')}>
            <button type="button" aria-pressed={mode === 'pick'} onClick={() => setMode('pick')}>{t('positions.pickAsset')}</button>
            <button type="button" aria-pressed={mode === 'new'} onClick={() => setMode('new')}>{t('positions.createAsset')}</button>
          </div>
          {mode === 'pick' ? (
            <Field label={t('positions.support')}>
              <select required value={assetId || ''} onChange={(e) => setAssetId(Number(e.target.value))}>
                <option value="">—</option>
                {(assets.data ?? []).map((a) => <option key={a.assetId} value={a.assetId}>{a.name} ({a.code})</option>)}
              </select>
            </Field>
          ) : <AssetFields value={draft} onChange={setDraft} />}
        </>
      )}
      <div className="row">
        <Field label={t('positions.interestOverride')}>
          <select value={p.interestMethod} onChange={(e) => setP({ ...p, interestMethod: e.target.value })}>
            <option value="">—</option>
            {['NONE', 'DAILY', 'FORTNIGHT'].map((m) => <option key={m} value={m}>{t(`assets.${m}`)}</option>)}
          </select>
        </Field>
        <Field label={t('positions.incomeDestination')}>
          <select value={p.incomeDestinationPositionId || ''} onChange={(e) => setP({ ...p, incomeDestinationPositionId: Number(e.target.value) })}>
            <option value="">—</option>
            {(others.data ?? []).filter((o) => o.positionId !== position?.positionId).map((o) => <option key={o.positionId} value={o.positionId}>{o.accountName} › {o.assetCode}</option>)}
          </select>
        </Field>
      </div>
      {(position || mode === 'pick') && (
        <div>
          <p className="small muted" style={{ margin: '0 0 8px' }}>{t('categories.positionHint')}</p>
          <CategoryFields value={p.categoryOverrideIds} inherited={assetOf?.categoryTagIds ?? []} onChange={(categoryOverrideIds) => setP({ ...p, categoryOverrideIds })} />
        </div>
      )}
      {position && <label className="check"><input type="checkbox" checked={p.closed} onChange={(e) => setP({ ...p, closed: e.target.checked })} />{t('positions.closed')}</label>}
      <FormActions busy={save.isPending} />
    </form>
  )
}

// ------------------------------------------------------------------ operation
const DEFAULT_SIGN: Record<string, 1 | -1> = { DEPOSIT: 1, BUY: 1, INTEREST: 1, DIVIDEND: 1, WITHDRAWAL: -1, SELL: -1, FEE: -1, TAX: -1 }

/** Selling (or moving out) more units than held is recorded, since the purchases may still be missing, but not silently. */
function HeldWarning({ position, quantity, given = 0 }: { position: Position | undefined; quantity: number; /** Units of the edited operation, already counted in what is held. */ given?: number }) {
  const app = useApp()
  const { t } = useTranslation()
  const market = position?.valuationMode === 'MARKET_PRICE' && quantity > 0
  const held = useGet<PositionDetail>(market ? `/positions/${position.positionId}` : null).data?.summary?.quantity
  if (!market || held == null || quantity <= num(held) + given + 1e-8) return null
  return <div className="alert warn" role="alert">{t('ops.moreThanHeld', { quantity: app.fmt.number(num(held) + given, 4), asset: position.assetCode })}</div>
}

export function OperationForm({ positions, positionId, operation, onDone }: { positions: Position[]; positionId?: number; operation?: Operation; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const types = (app.lists.OPERATION_TYPE ?? []).filter((v) => v.active)
  const [f, setF] = useState({
    positionId: operation?.positionId ?? positionId ?? positions[0]?.positionId ?? 0,
    operationTypeId: operation?.operationTypeId ?? types[0]?.listValueId ?? 0,
    operationDate: operation?.operationDate ?? today(),
    valueDate: operation?.valueDate ?? '',
    amount: operation ? String(Math.abs(num(operation.amount))) : '',
    quantity: operation?.quantity != null ? String(Math.abs(num(operation.quantity))) : '',
    unitPrice: operation?.unitPrice != null ? String(operation.unitPrice) : '',
    fees: operation?.fees != null ? String(operation.fees) : '',
    payee: operation?.payee ?? '',
    comment: operation?.comment ?? '',
    counterpartPositionId: 0,
  })
  const code = types.find((v) => v.listValueId === f.operationTypeId)?.code ?? ''
  const [direction, setDirection] = useState<1 | -1>(operation ? (num(operation.amount) < 0 ? -1 : 1) : DEFAULT_SIGN[code] ?? 1)
  const [lines, setLines] = useState<SplitLine[]>(() => splitLines(operation))
  const pos = positions.find((p) => p.positionId === f.positionId)
  const market = pos?.valuationMode === 'MARKET_PRICE'
  const isValuation = code === 'VALUATION'
  // A contract's fee or tax can be spread over the holdings of the account, one operation each.
  const spreadable = !operation && (code === 'FEE' || code === 'TAX') && positions.filter((p) => p.accountId === pos?.accountId && !p.closed).length > 1
  const [spread, setSpread] = useState<Spread | null>(null)
  const spreading = spreadable && spread != null
  const spreadData = useSpread(positions, pos?.accountId, f.operationDate, spreadable ? spread : null)
  // A negative amount means money out, whatever the direction shown.
  const sign = !isValuation && num(f.amount) < 0 ? -1 : direction
  const unsigned = (v: typeof f) => (num(v.amount) < 0 ? { ...v, amount: String(Math.abs(num(v.amount))) } : v)
  const form = useRef<HTMLFormElement>(null)
  const [recorded, setRecorded] = useState(false)
  const computed = useMemo(() => {
    const a = Math.abs(parseFloat(f.amount)), q = parseFloat(f.quantity), u = parseFloat(f.unitPrice)
    if (!f.amount && q && u) return { amount: (q * u).toFixed(2) }
    if (f.amount && q && !f.unitPrice) return { unitPrice: (a / q).toFixed(4) }
    return {}
  }, [f.amount, f.quantity, f.unitPrice])
  // `next`: stay in the dialog for another operation, with the same position, type, date and direction.
  const save = useWrite(async (next: boolean) => {
    setRecorded(false)
    if (spreading) {
      const lines = (spreadData.lines ?? []).filter((l) => l.on && Number(l.amount) > 0)
      if (lines.length === 0) throw new ApiError(400, 'spread_empty', 'Enter the amount of at least one holding')
      await api('POST', '/operations/batch', {
        operations: lines.map((l) => ({
          positionId: l.positionId, operationTypeId: f.operationTypeId, operationDate: f.operationDate, valueDate: f.valueDate || null,
          amount: Number(l.amount) * sign, quantity: l.quantity ? Number(l.quantity) * sign : null, unitPrice: l.quantity && l.price ? Number(l.price) : null,
          comment: f.comment || null,
        })),
      })
      return false
    }
    const amount = f.amount ? (isValuation ? Number(f.amount) : Math.abs(Number(f.amount)) * sign) : computed.amount ? Number(computed.amount) * sign : null
    const body = {
      positionId: f.positionId, operationTypeId: f.operationTypeId, operationDate: f.operationDate, valueDate: f.valueDate || null,
      amount, quantity: f.quantity ? Number(f.quantity) * sign : null, unitPrice: f.unitPrice ? Number(f.unitPrice) : null,
      fees: f.fees ? Number(f.fees) : null, payee: f.payee.trim() || null, comment: f.comment || null,
      counterpartPositionId: !operation && f.counterpartPositionId ? f.counterpartPositionId : null,
      // Category lines, on accounts that categorise their operations; elsewhere any lines are dropped.
      splits: pos?.categoriesEnabled && !isValuation ? splitsBody(lines, amount) : operation?.splits?.length ? [] : null,
    }
    await (operation ? api('PUT', `/operations/${operation.operationId}`, body) : api('POST', '/operations', body))
    return next
  }, (next) => {
    if (!next) return onDone()
    setF((v) => ({ ...v, valueDate: '', amount: '', quantity: '', unitPrice: '', fees: '', payee: '', comment: '', counterpartPositionId: 0 }))
    setDirection(sign)
    setLines([])
    setRecorded(true)
    form.current?.querySelector<HTMLInputElement>('input[type="date"]')?.focus()
  })
  const submit = (next: boolean) => { if (!save.isPending && form.current?.reportValidity()) save.mutate(next && !spreading) }
  // Ctrl+Enter from any field: save and enter the next one (when editing, just save). It runs after the field has taken its value.
  const latestSubmit = useRef(submit)
  latestSubmit.current = submit
  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key !== 'Enter' || !(e.ctrlKey || e.metaKey)) return
    e.preventDefault()
    if (!e.repeat) setTimeout(() => latestSubmit.current(!operation))
  }
  return (
    <form ref={form} className="form" onKeyDown={onKeyDown} onSubmit={(e) => { e.preventDefault(); if (!save.isPending) save.mutate(false) }}>
      <ErrorBox error={save.error ?? spreadData.error} />
      <div className="row">
        <Field label={t('ops.type')}>
          <select data-autofocus={operation ? undefined : true} value={f.operationTypeId} onChange={(e) => {
            const id = Number(e.target.value)
            setF({ ...f, operationTypeId: id })
            const c = types.find((v) => v.listValueId === id)?.code ?? ''
            if (DEFAULT_SIGN[c]) setDirection(DEFAULT_SIGN[c])
          }}>
            {types.map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
          </select>
        </Field>
        {!spreading && (
          <Field label={t('ops.position')}>
            <select value={f.positionId} onChange={(e) => setF({ ...f, positionId: Number(e.target.value) })}>
              {positions.map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
            </select>
          </Field>
        )}
      </div>
      {spreadable && <label className="check"><input type="checkbox" checked={spread != null} onChange={(e) => setSpread(e.target.checked ? emptySpread : null)} />{t('ops.spread')}</label>}
      <div className="row">
        <Field label={t('ops.operationDate')}><input type="date" required value={f.operationDate} onChange={(e) => setF({ ...f, operationDate: e.target.value })} /></Field>
        {!isValuation && <InOut sign={sign} onChange={(s) => { setDirection(s); setF(unsigned) }} />}
      </div>
      {spreading && <FeeSpread data={spreadData} onChange={setSpread} />}
      <div className="row">
        {!spreading && pos?.categoriesEnabled && !isValuation && (
          <Field label={t('ops.payee')}><input value={f.payee} onChange={(e) => setF({ ...f, payee: e.target.value })} /></Field>
        )}
        <Field label={t('app.comment')} error={code === 'ADJUSTMENT' && !f.comment ? t('ops.commentRequired') : undefined}>
          <input value={f.comment} required={code === 'ADJUSTMENT'} onChange={(e) => setF({ ...f, comment: e.target.value })} />
        </Field>
      </div>
      {!spreading && <>
        <div className="row">
          <Field label={isValuation ? t('ops.balance') : t('ops.amount')}>
            <AmountInput data-autofocus={operation ? true : undefined} allowNegative={!isValuation} value={f.amount} placeholder={computed.amount} onChange={(v) => setF({ ...f, amount: v })}
              onBlur={() => { if (!isValuation) { setDirection(sign); setF(unsigned) } }} />
          </Field>
          {market && !isValuation && <Field label={t('ops.quantity')}><AmountInput digits={8} value={f.quantity} onChange={(v) => setF({ ...f, quantity: v })} /></Field>}
          {market && !isValuation && <Field label={t('ops.unitPrice')}><AmountInput digits={6} value={f.unitPrice} placeholder={computed.unitPrice} onChange={(v) => setF({ ...f, unitPrice: v })} /></Field>}
        </div>
        {market && !isValuation && <p className="small muted" style={{ margin: 0 }}>{t('ops.computeHint')}</p>}
        {sign < 0 && !isValuation && <HeldWarning position={pos} quantity={Math.abs(num(f.quantity))} given={operation?.positionId === f.positionId ? -num(operation.quantity) : 0} />}
        {pos?.categoriesEnabled && !isValuation && (
          <SplitEditor lines={lines} onChange={setLines} total={Math.abs(parseFloat(f.amount)) || 0} currency={pos.currency} />
        )}
      </>}
      {!operation && ['BUY', 'SELL', 'TRANSFER'].includes(code) && (
        <Field label={t('ops.counterpart')}>
          <select value={f.counterpartPositionId || ''} onChange={(e) => setF({ ...f, counterpartPositionId: Number(e.target.value) })}>
            <option value="">—</option>
            {positions.filter((p) => p.positionId !== f.positionId).map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
          </select>
        </Field>
      )}
      <div className="row">
        <Field label={t('ops.valueDate')}><input type="date" value={f.valueDate} placeholder={f.operationDate} onChange={(e) => setF({ ...f, valueDate: e.target.value })} /></Field>
        {!spreading && <Field label={t('ops.fees')}><AmountInput value={f.fees} onChange={(v) => setF({ ...f, fees: v })} /></Field>}
      </div>
      {!operation && !spreading && (
        <div className="next-operation">
          <Button icon="next" small type="button" aria-keyshortcuts="Control+Enter" disabled={save.isPending} onClick={() => submit(true)}>{t('ops.saveAndNext')} <kbd>Ctrl+↵</kbd></Button>
          <span className="small muted" role="status">{recorded ? t('ops.recordedNext') : ''}</span>
        </div>
      )}
      {operation?.transferId && <p className="small muted" style={{ margin: 0 }}>{t('ops.linked')}</p>}
      <FormActions busy={save.isPending} disabled={spreading && !spreadData.lines} />
    </form>
  )
}

export function TransferForm({ positions, from, onDone }: { positions: Position[]; from?: number; onDone: () => void }) {
  const { t } = useTranslation()
  const [f, setF] = useState({ fromPositionId: from ?? positions[0]?.positionId ?? 0, toPositionId: 0, operationDate: today(), valueDate: '', amount: '', fees: '', fromQuantity: '', toQuantity: '', comment: '' })
  const fromPos = positions.find((p) => p.positionId === f.fromPositionId)
  const toPos = positions.find((p) => p.positionId === f.toPositionId)
  const save = useWrite(() => api('POST', '/operations/transfer', {
    ...f, valueDate: f.valueDate || null, amount: Number(f.amount), fees: f.fees ? Number(f.fees) : null,
    fromQuantity: f.fromQuantity ? Number(f.fromQuantity) : null, toQuantity: f.toQuantity ? Number(f.toQuantity) : null, comment: f.comment || null,
  }), onDone)
  const opt = (p: Position) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      <div className="row">
        <Field label={t('ops.fromPosition')}><select data-autofocus value={f.fromPositionId} onChange={(e) => setF({ ...f, fromPositionId: Number(e.target.value) })}>{positions.map(opt)}</select></Field>
        <Field label={t('ops.toPosition')}><select required value={f.toPositionId || ''} onChange={(e) => setF({ ...f, toPositionId: Number(e.target.value) })}><option value="">—</option>{positions.filter((p) => p.positionId !== f.fromPositionId).map(opt)}</select></Field>
      </div>
      <div className="row">
        <Field label={t('ops.operationDate')}><input type="date" required value={f.operationDate} onChange={(e) => setF({ ...f, operationDate: e.target.value })} /></Field>
        <Field label={t('ops.valueDate')}><input type="date" value={f.valueDate} onChange={(e) => setF({ ...f, valueDate: e.target.value })} /></Field>
      </div>
      <div className="row">
        <Field label={t('ops.amount')}><AmountInput required value={f.amount} onChange={(v) => setF({ ...f, amount: v })} /></Field>
        <Field label={t('ops.fees')}><AmountInput value={f.fees} onChange={(v) => setF({ ...f, fees: v })} /></Field>
      </div>
      {(fromPos?.valuationMode === 'MARKET_PRICE' || toPos?.valuationMode === 'MARKET_PRICE') && (
        <div className="row">
          {fromPos?.valuationMode === 'MARKET_PRICE' && <Field label={`${t('ops.quantity')} · ${fromPos.assetCode}`}><AmountInput digits={8} value={f.fromQuantity} onChange={(v) => setF({ ...f, fromQuantity: v })} /></Field>}
          {toPos?.valuationMode === 'MARKET_PRICE' && <Field label={`${t('ops.quantity')} · ${toPos.assetCode}`}><AmountInput digits={8} value={f.toQuantity} onChange={(v) => setF({ ...f, toQuantity: v })} /></Field>}
        </div>
      )}
      <HeldWarning position={fromPos} quantity={Math.abs(num(f.fromQuantity))} />
      <Field label={t('app.comment')}><input value={f.comment} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
      <FormActions busy={save.isPending} />
    </form>
  )
}

export function IncomeForm({ positions, source, onDone }: { positions: Position[]; source?: number; onDone: () => void }) {
  const { t } = useTranslation()
  const src = positions.find((p) => p.positionId === source)
  const [f, setF] = useState({ sourcePositionId: source ?? positions[0]?.positionId ?? 0, destinationPositionId: src?.incomeDestinationPositionId ?? 0, operationDate: today(), amount: '', comment: '' })
  const save = useWrite(() => api('POST', '/operations/income', { ...f, amount: Number(f.amount), comment: f.comment || null }), onDone)
  const opt = (p: Position) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <p className="small muted" style={{ margin: 0 }}>{t('ops.incomeHint')}</p>
      <ErrorBox error={save.error} />
      <div className="row">
        <Field label={t('ops.sourcePosition')}><select data-autofocus value={f.sourcePositionId} onChange={(e) => {
          const id = Number(e.target.value)
          setF({ ...f, sourcePositionId: id, destinationPositionId: positions.find((p) => p.positionId === id)?.incomeDestinationPositionId ?? f.destinationPositionId })
        }}>{positions.map(opt)}</select></Field>
        <Field label={t('ops.destination')}><select required value={f.destinationPositionId || ''} onChange={(e) => setF({ ...f, destinationPositionId: Number(e.target.value) })}><option value="">—</option>{positions.filter((p) => p.positionId !== f.sourcePositionId).map(opt)}</select></Field>
      </div>
      <div className="row">
        <Field label={t('ops.operationDate')}><input type="date" required value={f.operationDate} onChange={(e) => setF({ ...f, operationDate: e.target.value })} /></Field>
        <Field label={t('ops.amount')}><AmountInput required value={f.amount} onChange={(v) => setF({ ...f, amount: v })} /></Field>
      </div>
      <Field label={t('app.comment')}><input value={f.comment} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
      <FormActions busy={save.isPending} />
    </form>
  )
}
