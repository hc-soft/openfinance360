import { useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import { LOAN_CHANGE_EFFECTS, LOAN_KINDS, PROPERTY_USAGES } from '../api/types'
import type { Dec, Loan, LoanChangeEffect, LoanKind, Position, PrepaymentMode, Property, PropertyUsage, ScheduleRow } from '../api/types'
import { Confirm, ErrorBox, Field, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { num, today } from '../lib/format'

const SCEN = ['pessimistic', 'prudent', 'central', 'optimistic'] as const
const PCT: Record<(typeof SCEN)[number], number> = { pessimistic: 10, prudent: 25, central: 50, optimistic: 75 }

/** Fraction → percent text ('' when not set). */
const toPct = (v: Dec | null | undefined) => (v == null || v === '' ? '' : String(Math.round(num(v) * 1e6) / 1e4))
/** Percent text → fraction (null when empty). */
const fromPct = (s: string) => (s.trim() === '' ? null : Number(s) / 100)
const txt = (v: Dec | null | undefined) => (v == null ? '' : String(v))
const orNull = (s: string) => (s.trim() === '' ? null : s)

function PositionSelect({ value, onChange, positions, disabled, empty }: {
  value: number | null; onChange: (v: number | null) => void; positions: Position[]; disabled?: boolean; empty: string
}) {
  return (
    <select value={value ?? ''} disabled={disabled} onChange={(e) => onChange(e.target.value ? Number(e.target.value) : null)}>
      <option value="">{empty}</option>
      {positions.filter((p) => !p.closed || p.positionId === value).map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
    </select>
  )
}

// ---------------------------------------------------------------- properties

function PropertyForm({ property, onDone }: { property?: Property; onDone: (p: Property) => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const positions = useGet<Position[]>('/positions').data ?? []
  const canEdit = app.permissions?.role !== 'READER'
  const p = property
  const [f, setF] = useState({
    name: p?.name ?? '', usage: (p?.usage ?? 'MAIN_RESIDENCE') as PropertyUsage, ownershipPct: txt(p?.ownershipPct ?? 100), positionId: p?.positionId ?? null,
    acquisitionDate: p?.acquisitionDate ?? '', acquisitionPrice: txt(p?.acquisitionPrice), acquisitionFees: txt(p?.acquisitionFees),
    growth: Object.fromEntries(SCEN.map((k) => [k, toPct(p?.growth[k])])) as Record<(typeof SCEN)[number], string>,
    monthlyRent: txt(p?.monthlyRent), rentGrowth: toPct(p?.rentGrowth), vacancyPct: txt(p?.vacancyPct), managementPct: txt(p?.managementPct),
    propertyTax: txt(p?.propertyTax), condoFees: txt(p?.condoFees), insurance: txt(p?.insurance), otherCharges: txt(p?.otherCharges),
    incomePositionId: p?.incomePositionId ?? null, comment: p?.comment ?? '',
  })
  const body = () => ({
    name: f.name, usage: f.usage, ownershipPct: f.ownershipPct || '100', positionId: f.positionId, acquisitionDate: orNull(f.acquisitionDate),
    acquisitionPrice: orNull(f.acquisitionPrice), acquisitionFees: orNull(f.acquisitionFees),
    growth: Object.fromEntries(SCEN.map((k) => [k, fromPct(f.growth[k])])),
    monthlyRent: orNull(f.monthlyRent), rentGrowth: fromPct(f.rentGrowth), vacancyPct: orNull(f.vacancyPct), managementPct: orNull(f.managementPct),
    propertyTax: orNull(f.propertyTax), condoFees: orNull(f.condoFees), insurance: orNull(f.insurance), otherCharges: orNull(f.otherCharges),
    incomePositionId: f.incomePositionId, comment: f.comment,
  })
  const save = useWrite(() => p ? api<Property>('PUT', `/properties/${p.propertyId}`, body()) : api<Property>('POST', '/properties', body()), onDone)
  const def = p?.defaultGrowth
  const num_ = (k: keyof typeof f, label: string, hint?: string, step = 'any') => (
    <Field label={label} hint={hint}>
      <input type="number" step={step} min="0" value={f[k] as string} disabled={!canEdit} onChange={(e) => setF({ ...f, [k]: e.target.value })} />
    </Field>
  )
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      <div className="row">
        <Field label={t('realEstate.name')}><input required value={f.name} disabled={!canEdit} placeholder={t('realEstate.namePlaceholder')} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
        <Field label={t('realEstate.usage')} hint={t(`realEstate.usageHint.${f.usage}`)}>
          <select value={f.usage} disabled={!canEdit} onChange={(e) => setF({ ...f, usage: e.target.value as PropertyUsage })}>
            {PROPERTY_USAGES.map((u) => <option key={u} value={u}>{t(`realEstate.usages.${u}`)}</option>)}
          </select>
        </Field>
        {num_('ownershipPct', t('realEstate.ownershipPct'), t('realEstate.ownershipHint'))}
      </div>
      <div className="row">
        <Field label={t('realEstate.acquisitionDate')}><input type="date" value={f.acquisitionDate} disabled={!canEdit} onChange={(e) => setF({ ...f, acquisitionDate: e.target.value })} /></Field>
        {num_('acquisitionPrice', t('realEstate.acquisitionPrice'))}
        {num_('acquisitionFees', t('realEstate.acquisitionFees'), t('realEstate.acquisitionFeesHint'))}
      </div>
      <Field label={t('realEstate.position')} hint={t('realEstate.positionHint')}>
        <PositionSelect value={f.positionId} onChange={(v) => setF({ ...f, positionId: v })} positions={positions} disabled={!canEdit} empty={t('realEstate.noPosition')} />
      </Field>
      <fieldset className="scenario-row">
        <legend>{t('realEstate.growth')}</legend>
        <div className="row">
          {SCEN.map((k) => (
            <Field key={k} label={`${t(`projection.${k}`)} · P${PCT[k]}`} hint={def?.[k] != null ? t('projection.defaultValue', { value: toPct(def[k]) }) : undefined}>
              <input type="number" step="any" inputMode="decimal" value={f.growth[k]} disabled={!canEdit} placeholder={toPct(def?.[k])}
                aria-label={`${t('realEstate.growth')} · ${t(`projection.${k}`)}`} onChange={(e) => setF({ ...f, growth: { ...f.growth, [k]: e.target.value } })} />
            </Field>
          ))}
        </div>
        <p className="small muted" style={{ margin: '4px 0 0' }}>{t('realEstate.growthHint')}</p>
      </fieldset>
      {f.usage === 'RENTAL' && (
        <fieldset className="scenario-row">
          <legend>{t('realEstate.rental')}</legend>
          <div className="row">
            {num_('monthlyRent', t('realEstate.monthlyRent'), t('realEstate.monthlyRentHint'))}
            <Field label={t('realEstate.rentGrowth')} hint={t('realEstate.rentGrowthHint')}>
              <input type="number" step="any" value={f.rentGrowth} disabled={!canEdit} onChange={(e) => setF({ ...f, rentGrowth: e.target.value })} />
            </Field>
            {num_('vacancyPct', t('realEstate.vacancyPct'), t('realEstate.vacancyHint'))}
            {num_('managementPct', t('realEstate.managementPct'), t('realEstate.managementHint'))}
          </div>
          <div className="row">
            {num_('propertyTax', t('realEstate.propertyTax'))}
            {num_('condoFees', t('realEstate.condoFees'))}
            {num_('insurance', t('realEstate.insurance'))}
            {num_('otherCharges', t('realEstate.otherCharges'), t('realEstate.otherChargesHint'))}
          </div>
          <Field label={t('realEstate.incomePosition')} hint={t('realEstate.incomePositionHint')}>
            <PositionSelect value={f.incomePositionId} onChange={(v) => setF({ ...f, incomePositionId: v })} positions={positions} disabled={!canEdit} empty={t('realEstate.keptAsCash')} />
          </Field>
        </fieldset>
      )}
      <Field label={t('app.comment')}><input value={f.comment} disabled={!canEdit} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
      {canEdit && <div className="form-actions"><button className="btn primary" disabled={save.isPending}>{t('app.save')}</button></div>}
    </form>
  )
}

/** Dated valuations of a property (one a year, an appraisal…): the latest on or before today is its current value. */
function Valuations({ property, onChange }: { property: Property; onChange: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const canEdit = app.permissions?.role !== 'READER'
  const [f, setF] = useState({ valueDate: today(), value: '', comment: '' })
  const add = useWrite(() => api('POST', `/properties/${property.propertyId}/values`, f), () => { setF({ ...f, value: '', comment: '' }); onChange() })
  const del = useWrite((id: number) => api('DELETE', `/properties/${property.propertyId}/values/${id}`), onChange)
  const sorted = [...property.values].sort((a, b) => b.valueDate.localeCompare(a.valueDate))
  return (
    <div className="form">
      <p className="small muted" style={{ margin: 0 }}>{t('realEstate.valuesHint')}</p>
      <ErrorBox error={add.error ?? del.error} />
      {sorted.length === 0 ? <p className="muted small">{t('realEstate.noValues')}</p> : (
        <table className="data num">
          <thead><tr><th className="left">{t('app.date')}</th><th>{t('realEstate.value')}</th><th>{t('realEstate.change')}</th><th className="left">{t('app.comment')}</th><th /></tr></thead>
          <tbody>
            {sorted.map((v, i) => {
              const prev = sorted[i + 1]
              const ch = prev && num(prev.value) > 0 ? num(v.value) / num(prev.value) - 1 : null
              return (
                <tr key={v.propertyValueId}>
                  <td className="left">{app.fmt.date(v.valueDate)}</td>
                  <td>{app.fmt.money(v.value)}</td>
                  <td className={ch == null ? 'muted' : ch >= 0 ? 'gain' : 'loss'}>{ch == null ? '—' : app.fmt.pct(ch, true)}</td>
                  <td className="left muted">{v.comment}</td>
                  <td>{canEdit && <button type="button" className="btn ghost small danger" onClick={() => del.mutate(v.propertyValueId)}>{t('app.delete')}</button>}</td>
                </tr>
              )
            })}
          </tbody>
        </table>
      )}
      {canEdit && (
        <form className="row" onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
          <Field label={t('app.date')}><input type="date" required value={f.valueDate} onChange={(e) => setF({ ...f, valueDate: e.target.value })} /></Field>
          <Field label={t('realEstate.value')}><input type="number" min="0" step="any" required value={f.value} onChange={(e) => setF({ ...f, value: e.target.value })} /></Field>
          <Field label={t('app.comment')}><input value={f.comment} placeholder={t('realEstate.valueCommentPlaceholder')} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
          <button className="btn" style={{ alignSelf: 'end', flex: '0 0 auto' }} disabled={add.isPending}>{t('realEstate.addValue')}</button>
        </form>
      )}
    </div>
  )
}

function RentalSummary({ p }: { p: Property }) {
  const app = useApp()
  const { t } = useTranslation()
  const r = p.rental
  if (!r) return null
  return (
    <section className="figures" aria-label={t('realEstate.rental')}>
      <div><p className="k">{t('realEstate.grossRent')}</p><p className="v num">{app.fmt.money(r.grossRent)}</p><p className="s">{t('realEstate.perYearWhole')}</p></div>
      <div>
        <p className="k">{t('realEstate.netIncome')}</p><p className="v num">{app.fmt.money(r.netIncome)}</p>
        <p className="s num">− {app.fmt.money(num(r.vacancy) + num(r.management))} {t('realEstate.vacancyManagement')} · − {app.fmt.money(r.charges)} {t('realEstate.charges')}</p>
      </div>
      <div><p className="k">{t('realEstate.grossYield')}</p><p className="v num">{r.grossYield == null ? '—' : app.fmt.pct(r.grossYield, false)}</p><p className="s">{t('realEstate.onCurrentValue')}</p></div>
      <div>
        <p className="k">{t('realEstate.netYield')}</p><p className="v num">{r.netYield == null ? '—' : app.fmt.pct(r.netYield, false)}</p>
        <p className="s">{r.netYieldOnCost != null ? t('realEstate.onCost', { rate: app.fmt.pct(r.netYieldOnCost, false) }) : t('realEstate.beforeTax')}</p>
      </div>
      {r.cashFlow != null && (
        <div><p className="k">{t('realEstate.cashFlow')}</p><p className={`v num ${num(r.cashFlow) >= 0 ? 'gain' : 'loss'}`}>{app.fmt.signedMoney(r.cashFlow)}</p><p className="s">{t('realEstate.cashFlowHint')}</p></div>
      )}
    </section>
  )
}

// ---------------------------------------------------------------- loans

function LoanForm({ loan, properties, onDone }: { loan?: Loan; properties: Property[]; onDone: (l: Loan) => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const positions = useGet<Position[]>('/positions').data ?? []
  const canEdit = app.permissions?.role !== 'READER'
  const l = loan
  const [f, setF] = useState({
    name: l?.name ?? '', kind: (l?.kind ?? 'MORTGAGE') as LoanKind, propertyId: l?.propertyId ?? null, principal: txt(l?.principal),
    annualRate: toPct(l?.annualRate), durationMonths: txt(l?.durationMonths), startDate: l?.startDate ?? today(),
    insuranceMonthly: txt(l?.insuranceMonthly ?? ''), ownershipPct: txt(l?.ownershipPct ?? 100), paymentPositionId: l?.paymentPositionId ?? null, comment: l?.comment ?? '',
  })
  const body = () => ({
    ...f, annualRate: fromPct(f.annualRate) ?? 0, durationMonths: Number(f.durationMonths), insuranceMonthly: f.insuranceMonthly || '0', ownershipPct: f.ownershipPct || '100',
  })
  const save = useWrite(() => l ? api<Loan>('PUT', `/loans/${l.loanId}`, body()) : api<Loan>('POST', '/loans', body()), onDone)
  // Instalment as typed, before saving.
  const preview = useMemo(() => {
    const p = Number(f.principal), n = Number(f.durationMonths), r = (Number(f.annualRate) || 0) / 1200
    if (!(p > 0 && n > 0)) return null
    return r === 0 ? p / n : (p * r) / (1 - Math.pow(1 + r, -n))
  }, [f.principal, f.durationMonths, f.annualRate])
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value })
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      <div className="row">
        <Field label={t('realEstate.name')}><input required value={f.name} disabled={!canEdit} placeholder={t('loans.namePlaceholder')} onChange={set('name')} /></Field>
        <Field label={t('loans.kind')}>
          <select value={f.kind} disabled={!canEdit} onChange={(e) => setF({ ...f, kind: e.target.value as LoanKind })}>
            {LOAN_KINDS.map((k) => <option key={k} value={k}>{t(`loans.kinds.${k}`)}</option>)}
          </select>
        </Field>
        <Field label={t('loans.property')}>
          <select value={f.propertyId ?? ''} disabled={!canEdit} onChange={(e) => setF({ ...f, propertyId: e.target.value ? Number(e.target.value) : null })}>
            <option value="">—</option>
            {properties.map((p) => <option key={p.propertyId} value={p.propertyId}>{p.name}</option>)}
          </select>
        </Field>
      </div>
      <div className="row">
        <Field label={t('loans.principal')}><input type="number" min="0" step="any" required value={f.principal} disabled={!canEdit} onChange={set('principal')} /></Field>
        <Field label={t('loans.annualRate')} hint={t('loans.annualRateHint')}><input type="number" min="0" step="any" required value={f.annualRate} disabled={!canEdit} onChange={set('annualRate')} /></Field>
        <Field label={t('loans.durationMonths')} hint={Number(f.durationMonths) > 0 ? t('loans.durationYears', { years: Math.round(Number(f.durationMonths) / 12 * 10) / 10 }) : undefined}>
          <input type="number" min="1" max="600" step="1" required value={f.durationMonths} disabled={!canEdit} onChange={set('durationMonths')} />
        </Field>
        <Field label={t('loans.startDate')} hint={t('loans.startDateHint')}><input type="date" required value={f.startDate} disabled={!canEdit} onChange={set('startDate')} /></Field>
      </div>
      <div className="row">
        <Field label={t('loans.insuranceMonthly')}><input type="number" min="0" step="any" value={f.insuranceMonthly} disabled={!canEdit} onChange={set('insuranceMonthly')} /></Field>
        <Field label={t('loans.ownershipPct')} hint={t('loans.ownershipHint')}><input type="number" min="0" max="100" step="any" value={f.ownershipPct} disabled={!canEdit} onChange={set('ownershipPct')} /></Field>
        <Field label={t('loans.paymentPosition')} hint={t('loans.paymentPositionHint')}>
          <PositionSelect value={f.paymentPositionId} onChange={(v) => setF({ ...f, paymentPositionId: v })} positions={positions} disabled={!canEdit} empty={t('loans.paidFromIncome')} />
        </Field>
      </div>
      {preview != null && <p className="small muted" style={{ margin: 0 }}>{t('loans.instalmentPreview', { amount: app.fmt.money(preview, undefined, 2) })}</p>}
      <Field label={t('app.comment')}><input value={f.comment} disabled={!canEdit} onChange={set('comment')} /></Field>
      {canEdit && <div className="form-actions"><button className="btn primary" disabled={save.isPending}>{t('app.save')}</button></div>}
    </form>
  )
}

function Prepayments({ loan, onChange }: { loan: Loan; onChange: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const canEdit = app.permissions?.role !== 'READER'
  const [f, setF] = useState({ prepaymentDate: today(), amount: '', mode: 'REDUCE_DURATION' as PrepaymentMode, fees: '', comment: '' })
  const add = useWrite(() => api('POST', `/loans/${loan.loanId}/prepayments`, { ...f, fees: f.fees || '0' }), () => { setF({ ...f, amount: '', fees: '', comment: '' }); onChange() })
  const del = useWrite((id: number) => api('DELETE', `/loans/${loan.loanId}/prepayments/${id}`), onChange)
  return (
    <div className="form">
      <p className="small muted" style={{ margin: 0 }}>{t('loans.prepaymentsHint')}</p>
      <ErrorBox error={add.error ?? del.error} />
      {loan.prepayments.length > 0 && (
        <table className="data num">
          <thead><tr><th className="left">{t('app.date')}</th><th>{t('loans.amount')}</th><th className="left">{t('loans.mode')}</th><th>{t('loans.fees')}</th><th /></tr></thead>
          <tbody>
            {loan.prepayments.map((p) => (
              <tr key={p.loanPrepaymentId}>
                <td className="left">{app.fmt.date(p.prepaymentDate)}</td><td>{app.fmt.money(p.amount)}</td>
                <td className="left">{t(`loans.modes.${p.mode}`)}</td><td>{app.fmt.money(p.fees)}</td>
                <td>{canEdit && <button type="button" className="btn ghost small danger" onClick={() => del.mutate(p.loanPrepaymentId)}>{t('app.delete')}</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {canEdit && (
        <form className="row" onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
          <Field label={t('app.date')}><input type="date" required value={f.prepaymentDate} onChange={(e) => setF({ ...f, prepaymentDate: e.target.value })} /></Field>
          <Field label={t('loans.amount')}><input type="number" min="0" step="any" required value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></Field>
          <Field label={t('loans.mode')}>
            <select value={f.mode} onChange={(e) => setF({ ...f, mode: e.target.value as PrepaymentMode })}>
              {(['REDUCE_DURATION', 'REDUCE_INSTALMENT'] as const).map((m) => <option key={m} value={m}>{t(`loans.modes.${m}`)}</option>)}
            </select>
          </Field>
          <Field label={t('loans.fees')} hint={t('loans.feesHint')}><input type="number" min="0" step="any" value={f.fees} onChange={(e) => setF({ ...f, fees: e.target.value })} /></Field>
          <button className="btn" style={{ alignSelf: 'end', flex: '0 0 auto' }} disabled={add.isPending}>{t('loans.addPrepayment')}</button>
        </form>
      )}
    </div>
  )
}

/** Dated changes: new rate, duration, instalment or insurance from a date on (rescheduling, renegotiation). */
function LoanChanges({ loan, onChange }: { loan: Loan; onChange: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const canEdit = app.permissions?.role !== 'READER'
  const empty = { changeDate: today(), annualRate: '', effect: 'KEEP_END_DATE' as LoanChangeEffect, durationMonths: '', instalment: '', insuranceMonthly: '', fees: '', comment: '' }
  const [f, setF] = useState(empty)
  const body = () => ({
    changeDate: f.changeDate, annualRate: fromPct(f.annualRate), effect: f.effect,
    durationMonths: f.effect === 'SET_DURATION' ? Number(f.durationMonths) : null, instalment: f.effect === 'SET_INSTALMENT' ? f.instalment : null,
    insuranceMonthly: orNull(f.insuranceMonthly), fees: f.fees || '0', comment: orNull(f.comment),
  })
  const add = useWrite(() => api('POST', `/loans/${loan.loanId}/changes`, body()), () => { setF({ ...empty, changeDate: f.changeDate }); onChange() })
  const del = useWrite((id: number) => api('DELETE', `/loans/${loan.loanId}/changes/${id}`), onChange)
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value })
  // Instalments paid before a date: a bank gives the remaining duration, the form takes the total since the start.
  const paidBefore = (d: string) => (loan.schedule ?? []).filter((r) => r.date < d).length
  const effectText = (c: Loan['changes'][number]) =>
    c.effect === 'SET_DURATION' ? t('loans.effects.durationTo', { months: c.durationMonths, years: Math.round((c.durationMonths ?? 0) / 12 * 10) / 10 })
      : c.effect === 'SET_INSTALMENT' ? t('loans.effects.instalmentTo', { amount: app.fmt.money(c.instalment ?? 0, undefined, 2) })
        : t(`loans.effects.${c.effect}`)
  return (
    <div className="form">
      <p className="small muted" style={{ margin: 0 }}>{t('loans.changesHint')}</p>
      <ErrorBox error={add.error ?? del.error} />
      {loan.changes.length > 0 && (
        <div style={{ overflowX: 'auto' }}>
          <table className="data num">
            <thead><tr>
              <th className="left">{t('loans.from')}</th><th>{t('loans.newRate')}</th><th className="left">{t('loans.effect')}</th>
              <th>{t('loans.insuranceMonthly')}</th><th>{t('loans.fees')}</th><th className="left">{t('app.comment')}</th><th />
            </tr></thead>
            <tbody>
              {loan.changes.map((c) => (
                <tr key={c.loanChangeId}>
                  <td className="left">{app.fmt.date(c.changeDate)}</td>
                  <td>{c.annualRate != null ? app.fmt.pct(c.annualRate, false) : '—'}</td>
                  <td className="left">{effectText(c)}</td>
                  <td>{c.insuranceMonthly != null ? app.fmt.money(c.insuranceMonthly, undefined, 2) : '—'}</td>
                  <td>{num(c.fees) ? app.fmt.money(c.fees) : '—'}</td>
                  <td className="left">{c.comment ?? ''}</td>
                  <td>{canEdit && <button type="button" className="btn ghost small danger" onClick={() => del.mutate(c.loanChangeId)}>{t('app.delete')}</button>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {canEdit && (
        <form className="form" onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
          <div className="row">
            <Field label={t('loans.from')} hint={t('loans.fromHint')}><input type="date" required value={f.changeDate} onChange={set('changeDate')} /></Field>
            <Field label={t('loans.newRate')} hint={t('loans.newRateHint')}><input type="number" min="0" step="any" value={f.annualRate} onChange={set('annualRate')} /></Field>
            <Field label={t('loans.effect')}>
              <select value={f.effect} onChange={(e) => setF({ ...f, effect: e.target.value as LoanChangeEffect })}>
                {LOAN_CHANGE_EFFECTS.map((m) => <option key={m} value={m}>{t(`loans.effects.${m}`)}</option>)}
              </select>
            </Field>
            {f.effect === 'SET_DURATION' && (
              <Field label={t('loans.newDuration')} hint={Number(f.durationMonths) > 0 ? t('loans.newDurationRemaining', { years: Math.round(Number(f.durationMonths) / 12 * 10) / 10, remaining: Number(f.durationMonths) - paidBefore(f.changeDate) }) : t('loans.newDurationHint')}>
                <input type="number" min="1" max="600" step="1" required value={f.durationMonths} onChange={set('durationMonths')} />
              </Field>
            )}
            {f.effect === 'SET_INSTALMENT' && (
              <Field label={t('loans.newInstalment')} hint={t('loans.newInstalmentHint')}><input type="number" min="0" step="any" required value={f.instalment} onChange={set('instalment')} /></Field>
            )}
          </div>
          <div className="row">
            <Field label={t('loans.newInsurance')} hint={t('loans.newInsuranceHint')}><input type="number" min="0" step="any" value={f.insuranceMonthly} onChange={set('insuranceMonthly')} /></Field>
            <Field label={t('loans.fees')} hint={t('loans.changeFeesHint')}><input type="number" min="0" step="any" value={f.fees} onChange={set('fees')} /></Field>
            <Field label={t('app.comment')}><input value={f.comment} placeholder={t('loans.changeCommentPlaceholder')} onChange={set('comment')} /></Field>
            <button className="btn" style={{ alignSelf: 'end', flex: '0 0 auto' }} disabled={add.isPending}>{t('loans.addChange')}</button>
          </div>
        </form>
      )}
    </div>
  )
}

/** Amortisation schedule, by year (sums) or by month. */
function Schedule({ rows }: { rows: ScheduleRow[] }) {
  const app = useApp()
  const { t } = useTranslation()
  const [monthly, setMonthly] = useState(false)
  const lines = useMemo(() => {
    if (monthly) return rows.map((r) => ({ key: r.date, label: app.fmt.date(r.date, 'short'), ...r }))
    const by = new Map<string, ScheduleRow & { key: string; label: string }>()
    for (const r of rows) {
      const y = r.date.slice(0, 4)
      const a = by.get(y)
      if (!a) by.set(y, { ...r, key: y, label: y })
      else by.set(y, {
        ...a, instalment: num(a.instalment) + num(r.instalment), interest: num(a.interest) + num(r.interest), principal: num(a.principal) + num(r.principal),
        insurance: num(a.insurance) + num(r.insurance), prepayment: num(a.prepayment) + num(r.prepayment), fees: num(a.fees) + num(r.fees), balance: r.balance, rate: r.rate,
      })
    }
    return [...by.values()]
  }, [rows, monthly, app.fmt])
  const now = today()
  return (
    <div>
      <div className="card-head">
        <h3 className="section-title" style={{ margin: 0 }}>{t('loans.schedule')}</h3>
        <div role="group" className="segmented" aria-label={t('loans.schedule')}>
          <button type="button" aria-pressed={!monthly} onClick={() => setMonthly(false)}>{t('loans.byYear')}</button>
          <button type="button" aria-pressed={monthly} onClick={() => setMonthly(true)}>{t('loans.byMonth')}</button>
        </div>
      </div>
      <div style={{ overflowX: 'auto', maxHeight: 420 }}>
        <table className="data num">
          <thead><tr>
            <th className="left">{monthly ? t('app.date') : t('compound.year')}</th><th>{t('loans.rate')}</th><th>{t('loans.instalment')}</th><th>{t('loans.interest')}</th>
            <th>{t('loans.principalPart')}</th><th>{t('loans.insurance')}</th><th>{t('loans.prepayment')}</th><th>{t('loans.balance')}</th>
          </tr></thead>
          <tbody>
            {lines.map((r) => (
              <tr key={r.key} className={(monthly ? r.date < now : r.key < now.slice(0, 4)) ? 'muted' : undefined}>
                <td className="left">{r.label}</td><td>{app.fmt.pct(r.rate, false)}</td><td>{app.fmt.money(r.instalment, undefined, 2)}</td><td>{app.fmt.money(r.interest, undefined, 2)}</td>
                <td>{app.fmt.money(r.principal, undefined, 2)}</td><td>{app.fmt.money(r.insurance, undefined, 2)}</td>
                <td>{num(r.prepayment) ? app.fmt.money(r.prepayment, undefined, 2) : '—'}</td><td style={{ fontWeight: 500 }}>{app.fmt.money(r.balance, undefined, 2)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}

function LoanDetail({ id, properties, onChange }: { id: number; properties: Property[]; onChange: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const q = useGet<Loan>(`/loans/${id}`)
  const l = q.data
  if (!l) return q.error ? <ErrorBox error={q.error} /> : <Loading />
  const refresh = () => { q.refetch(); onChange() }
  return (
    <div className="form">
      <section className="figures">
        <div><p className="k">{t('loans.instalment')}</p><p className="v num">{app.fmt.money(l.currentInstalment, undefined, 2)}</p><p className="s num">{t('loans.plusInsurance', { amount: app.fmt.money(l.currentInsurance, undefined, 2) })}</p></div>
        <div><p className="k">{t('loans.rate')}</p><p className="v num">{app.fmt.pct(l.currentRate, false)}</p>{num(l.currentRate) !== num(l.annualRate) && <p className="s num">{t('loans.initialRate', { rate: app.fmt.pct(l.annualRate, false) })}</p>}</div>
        <div><p className="k">{t('loans.balanceToday')}</p><p className="v num">{app.fmt.money(l.balance)}</p><p className="s">{t('loans.endsOn', { date: app.fmt.date(l.endDate, 'short') })}</p></div>
        <div><p className="k">{t('loans.totalCost')}</p><p className="v num">{app.fmt.money(l.totalCost)}</p><p className="s num">{t('loans.costSplit', { interest: app.fmt.money(l.totalInterest), insurance: app.fmt.money(l.totalInsurance) })}</p></div>
      </section>
      <LoanForm key={`f-${l.loanId}`} loan={l} properties={properties} onDone={refresh} />
      <h3 className="section-title">{t('loans.changes')}</h3>
      <LoanChanges loan={l} onChange={refresh} />
      <h3 className="section-title">{t('loans.prepayments')}</h3>
      <Prepayments loan={l} onChange={refresh} />
      {l.schedule && <Schedule rows={l.schedule} />}
    </div>
  )
}

// ---------------------------------------------------------------- page

/** Real estate (main or secondary residence, rental) and loans, used by Projections. */
export default function RealEstate() {
  const app = useApp()
  const { t } = useTranslation()
  const [params, setParams] = useSearchParams()
  const props = useGet<Property[]>('/properties')
  const loans = useGet<Loan[]>('/loans')
  const [creating, setCreating] = useState<'property' | 'loan' | null>(null)
  const [deleting, setDeleting] = useState<{ kind: 'property' | 'loan'; id: number; name: string } | null>(null)
  const refresh = () => { props.refetch(); loans.refetch() }
  const del = useWrite((d: { kind: 'property' | 'loan'; id: number }) => api('DELETE', d.kind === 'property' ? `/properties/${d.id}` : `/loans/${d.id}`), () => { setDeleting(null); refresh() })
  const canEdit = app.permissions?.role !== 'READER'
  const openProperty = Number(params.get('property')) || null
  const openLoan = Number(params.get('loan')) || null
  const open = (k: 'property' | 'loan' | null, id?: number) => setParams(k && id ? { [k]: String(id) } : {}, { replace: true })
  const property = props.data?.find((p) => p.propertyId === openProperty)
  const loanName = loans.data?.find((l) => l.loanId === openLoan)?.name
  const propertyName = (id: number | null) => props.data?.find((p) => p.propertyId === id)?.name
  const totals = useMemo(() => {
    const held = (props.data ?? []).reduce((s, p) => s + num(p.heldValue), 0)
    const debt = (loans.data ?? []).reduce((s, l) => s + num(l.balance) * num(l.ownershipPct) / 100, 0)
    return { held, debt }
  }, [props.data, loans.data])
  return (
    <>
      <header className="page-head">
        <div>
          <p className="crumb"><Link to="/projections">{t('nav.projections')}</Link></p>
          <h1>{t('realEstate.title')}</h1>
          <p className="subtitle">{t('realEstate.intro')}</p>
        </div>
        <div className="toolbar">
          {canEdit && <button className="btn" onClick={() => setCreating('loan')}>{t('loans.new')}</button>}
          {canEdit && <button className="btn primary" onClick={() => setCreating('property')}>{t('realEstate.new')}</button>}
        </div>
      </header>
      <ErrorBox error={props.error ?? loans.error ?? del.error} />
      {!props.data || !loans.data ? <Loading /> : (
        <>
          {(props.data.length > 0 || loans.data.length > 0) && (
            <section className="figures" aria-label={t('realEstate.summary')}>
              <div><p className="k">{t('realEstate.heldValue')}</p><p className="v big num">{app.fmt.money(totals.held)}</p></div>
              <div><p className="k">{t('loans.balanceToday')}</p><p className="v num">{app.fmt.money(totals.debt)}</p><p className="s">{t('loans.shareBorne')}</p></div>
              <div><p className="k">{t('realEstate.netEquity')}</p><p className="v num">{app.fmt.money(totals.held - totals.debt)}</p></div>
            </section>
          )}
          <section className="card flush">
            <div className="card-head" style={{ padding: '18px 22px 0' }}><h2>{t('realEstate.properties')}</h2></div>
            {props.data.length === 0 ? <p className="empty">{t('realEstate.empty')}</p> : (
              <div style={{ overflowX: 'auto' }}>
                <table className="data num">
                  <thead><tr>
                    <th className="left">{t('realEstate.name')}</th><th>{t('realEstate.currentValue')}</th><th>{t('realEstate.heldValue')}</th>
                    <th>{t('loans.balance')}</th><th>{t('realEstate.netYield')}</th><th>{t('realEstate.cashFlow')}</th><th />
                  </tr></thead>
                  <tbody>
                    {props.data.map((p) => (
                      <tr key={p.propertyId} className="clickable" onClick={() => open('property', p.propertyId)}>
                        <td className="left name"><Link to={`/real-estate?property=${p.propertyId}`} onClick={(e) => e.stopPropagation()}>{p.name}</Link>
                          <span className="sub">{t(`realEstate.usages.${p.usage}`)}{num(p.ownershipPct) !== 100 ? ` · ${t('realEstate.share', { pct: num(p.ownershipPct) })}` : ''}</span></td>
                        <td>{app.fmt.money(p.currentValue)}<span className="sub">{p.currentValueDate ? app.fmt.date(p.currentValueDate, 'short') : t('realEstate.noValue')}</span></td>
                        <td style={{ fontWeight: 500 }}>{app.fmt.money(p.heldValue)}</td>
                        <td>{num(p.loanBalance) ? app.fmt.money(p.loanBalance) : '—'}</td>
                        <td>{p.rental?.netYield != null ? app.fmt.pct(p.rental.netYield, false) : '—'}
                          {p.rental?.grossYield != null && <span className="sub">{t('realEstate.grossShort', { rate: app.fmt.pct(p.rental.grossYield, false) })}</span>}</td>
                        <td className={p.rental?.cashFlow == null ? '' : num(p.rental.cashFlow) >= 0 ? 'gain' : 'loss'}>{p.rental?.cashFlow != null ? app.fmt.signedMoney(p.rental.cashFlow) : '—'}</td>
                        <td>{canEdit && <button className="btn ghost small danger" onClick={(e) => { e.stopPropagation(); setDeleting({ kind: 'property', id: p.propertyId, name: p.name }) }}>{t('app.delete')}</button>}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>
          <section className="card flush">
            <div className="card-head" style={{ padding: '18px 22px 0' }}><h2>{t('loans.title')}</h2></div>
            {loans.data.length === 0 ? <p className="empty">{t('loans.empty')}</p> : (
              <div style={{ overflowX: 'auto' }}>
                <table className="data num">
                  <thead><tr>
                    <th className="left">{t('realEstate.name')}</th><th>{t('loans.principal')}</th><th>{t('loans.annualRate')}</th>
                    <th>{t('loans.instalment')}</th><th>{t('loans.balanceToday')}</th><th>{t('loans.end')}</th><th />
                  </tr></thead>
                  <tbody>
                    {loans.data.map((l) => (
                      <tr key={l.loanId} className="clickable" onClick={() => open('loan', l.loanId)}>
                        <td className="left name"><Link to={`/real-estate?loan=${l.loanId}`} onClick={(e) => e.stopPropagation()}>{l.name}</Link>
                          <span className="sub">{t(`loans.kinds.${l.kind}`)}{l.propertyId ? ` · ${propertyName(l.propertyId)}` : ''}{num(l.ownershipPct) !== 100 ? ` · ${t('realEstate.share', { pct: num(l.ownershipPct) })}` : ''}</span></td>
                        <td>{app.fmt.money(l.principal)}<span className="sub">{t('loans.durationYears', { years: Math.round(l.durationMonths / 12 * 10) / 10 })}</span></td>
                        <td>{app.fmt.pct(l.currentRate, false)}{num(l.currentRate) !== num(l.annualRate) && <span className="sub">{t('loans.initialRate', { rate: app.fmt.pct(l.annualRate, false) })}</span>}</td>
                        <td>{app.fmt.money(l.currentInstalment, undefined, 2)}{num(l.currentInsurance) > 0 && <span className="sub">{t('loans.plusInsurance', { amount: app.fmt.money(l.currentInsurance, undefined, 2) })}</span>}</td>
                        <td style={{ fontWeight: 500 }}>{app.fmt.money(l.balance)}{num(l.ownershipPct) !== 100 && <span className="sub">{t('loans.yourShare', { amount: app.fmt.money(num(l.balance) * num(l.ownershipPct) / 100) })}</span>}</td>
                        <td>{app.fmt.date(l.endDate, 'short')}{l.changes.length > 0 && <span className="sub">{t('loans.changesCount', { count: l.changes.length })}</span>}{l.prepayments.length > 0 && <span className="sub">{t('loans.prepaymentsCount', { count: l.prepayments.length })}</span>}</td>
                        <td>{canEdit && <button className="btn ghost small danger" onClick={(e) => { e.stopPropagation(); setDeleting({ kind: 'loan', id: l.loanId, name: l.name }) }}>{t('app.delete')}</button>}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>
          <p className="small muted">{t('realEstate.method')}</p>
        </>
      )}
      <Modal title={t('realEstate.new')} open={creating === 'property'} onClose={() => setCreating(null)} wide>
        {creating === 'property' && <PropertyForm onDone={(p) => { setCreating(null); refresh(); open('property', p.propertyId) }} />}
      </Modal>
      <Modal title={t('loans.new')} open={creating === 'loan'} onClose={() => setCreating(null)} wide>
        {creating === 'loan' && <LoanForm properties={props.data ?? []} onDone={(l) => { setCreating(null); refresh(); open('loan', l.loanId) }} />}
      </Modal>
      <Modal title={property?.name ?? ''} open={!!property} onClose={() => open(null)} wide>
        {property && (
          <div className="form">
            <RentalSummary p={property} />
            <PropertyForm key={`p-${property.propertyId}`} property={property} onDone={refresh} />
            <h3 className="section-title">{t('realEstate.values')}</h3>
            <Valuations property={property} onChange={refresh} />
          </div>
        )}
      </Modal>
      <Modal title={loanName ?? ''} open={!!openLoan && !!loanName} onClose={() => open(null)} wide>
        {openLoan && <LoanDetail id={openLoan} properties={props.data ?? []} onChange={refresh} />}
      </Modal>
      {deleting && (
        <Confirm text={t(deleting.kind === 'property' ? 'realEstate.confirmDelete' : 'loans.confirmDelete', { name: deleting.name })}
          onClose={() => setDeleting(null)} onConfirm={() => del.mutate(deleting)} />
      )}
    </>
  )
}

