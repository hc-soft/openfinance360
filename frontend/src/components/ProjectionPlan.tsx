import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { DcaYear, Frequency, PositionProjection, ProjectionPlan } from '../api/types'
import { useApp } from '../lib/app'
import { num } from '../lib/format'
import { FREQUENCIES } from './OperationTools'
import { ErrorBox, Field, InOut } from './Ui'

/** Supports held in the projected positions, once each. */
const supportsOf = (positions: PositionProjection[]) =>
  [...new Map(positions.map((p) => [p.assetId, { assetId: p.assetId, name: p.assetName, code: p.assetCode }])).values()].sort((a, b) => a.name.localeCompare(b.name))

/**
 * DCA per year on a support: replaces its DCA plans (recurring deposits and buys) for the years set; 0 stops it that year.
 * Saved in the workspace, unlike the DCA simulations.
 */
export function DcaPerYear({ positions, currency }: { positions: PositionProjection[]; currency?: string }) {
  const app = useApp()
  const { t } = useTranslation()
  const canEdit = app.permissions?.role !== 'READER'
  const q = useGet<ProjectionPlan>('/projection-plan')
  const supports = supportsOf(positions)
  const next = new Date().getFullYear() + 1
  const [f, setF] = useState({ assetId: 0, fromYear: String(next), toYear: String(next + 4), yearlyAmount: '', frequency: 'MONTHLY' as Frequency })
  const save = useWrite(() => api('POST', '/projection-plan/dca', {
    assetId: f.assetId, fromYear: Number(f.fromYear), toYear: f.toYear ? Number(f.toYear) : null, yearlyAmount: f.yearlyAmount || '0', frequency: f.frequency,
  }), () => setF({ ...f, yearlyAmount: '' }))
  const del = useWrite((id: number) => api('DELETE', `/projection-plan/dca/${id}`))
  const byAsset = new Map<number, DcaYear[]>()
  for (const d of q.data?.dcaYears ?? []) byAsset.set(d.assetId, [...(byAsset.get(d.assetId) ?? []), d])
  const held = new Set(positions.map((p) => p.assetId))
  return (
    <section className="card" aria-labelledby="dca-year">
      <div className="card-head"><h2 id="dca-year">{t('plan.dcaTitle')}</h2></div>
      <p className="small muted" style={{ marginTop: 0 }}>{t('plan.dcaIntro')}</p>
      <ErrorBox error={q.error ?? save.error ?? del.error} />
      {byAsset.size > 0 && (
        <div className="plan-list">
          {[...byAsset.entries()].map(([assetId, rows]) => (
            <div key={assetId} className="plan-row">
              <span className="plan-name">{rows[0].assetName} <span className="muted small">{rows[0].assetCode}{held.has(assetId) ? '' : ` · ${t('plan.notInSelection')}`}</span></span>
              <span className="plan-chips">
                {rows.map((d) => (
                  <span key={d.dcaYearId} className="chip num" title={t(`ops.${d.frequency}`)}>
                    <b>{d.year}</b> {num(d.yearlyAmount) === 0 ? t('plan.stopped') : app.fmt.money(d.yearlyAmount, currency)}
                    {canEdit && <button type="button" className="chip-x" aria-label={`${t('app.delete')} ${d.year}`} onClick={() => del.mutate(d.dcaYearId)}>×</button>}
                  </span>
                ))}
              </span>
            </div>
          ))}
        </div>
      )}
      {canEdit && (
        <form className="row sim-row" style={{ marginTop: 12 }} onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
          <Field label={t('dca.byAsset')}>
            <select required value={f.assetId || ''} onChange={(e) => setF({ ...f, assetId: Number(e.target.value) })}>
              <option value="">—</option>
              {supports.map((s) => <option key={s.assetId} value={s.assetId}>{s.name} ({s.code})</option>)}
            </select>
          </Field>
          <Field label={t('plan.fromYear')}><input type="number" min="2000" max="2200" required value={f.fromYear} onChange={(e) => setF({ ...f, fromYear: e.target.value })} /></Field>
          <Field label={t('plan.toYear')}><input type="number" min="2000" max="2200" value={f.toYear} onChange={(e) => setF({ ...f, toYear: e.target.value })} /></Field>
          <Field label={t('dca.yearlyAmount')} hint={t('plan.zeroHint')}><input type="number" min="0" step="any" value={f.yearlyAmount} onChange={(e) => setF({ ...f, yearlyAmount: e.target.value })} /></Field>
          <Field label={t('ops.frequency')}>
            <select value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value as Frequency })}>{FREQUENCIES.map((x) => <option key={x} value={x}>{t(`ops.${x}`)}</option>)}</select>
          </Field>
          <button className="btn primary" style={{ alignSelf: 'end', flex: '0 0 auto', marginBottom: 20 }} disabled={save.isPending || !f.assetId}>{t('plan.setYears')}</button>
        </form>
      )}
    </section>
  )
}

/** One-off income or expense (a car in 2030, an inheritance…): into or out of a position, else spread over the wealth pro rata. */
export function OneOffEvents({ positions, currency }: { positions: PositionProjection[]; currency?: string }) {
  const app = useApp()
  const { t } = useTranslation()
  const canEdit = app.permissions?.role !== 'READER'
  const q = useGet<ProjectionPlan>('/projection-plan')
  const [f, setF] = useState({ label: '', eventDate: `${new Date().getFullYear() + 1}-01-01`, amount: '', sign: -1 as 1 | -1, positionId: 0 })
  const add = useWrite(() => api('POST', '/projection-plan/events', {
    label: f.label, eventDate: f.eventDate, amount: String(f.sign * Math.abs(Number(f.amount))), positionId: f.positionId || null,
  }), () => setF({ ...f, label: '', amount: '' }))
  const del = useWrite((id: number) => api('DELETE', `/projection-plan/events/${id}`))
  const pos = (id: number | null) => positions.find((p) => p.positionId === id)
  const events = q.data?.events ?? []
  return (
    <section className="card" aria-labelledby="one-off">
      <div className="card-head"><h2 id="one-off">{t('plan.eventsTitle')}</h2></div>
      <p className="small muted" style={{ marginTop: 0 }}>{t('plan.eventsIntro')}</p>
      <ErrorBox error={q.error ?? add.error ?? del.error} />
      {events.length > 0 && (
        <table className="data num" style={{ marginBottom: 12 }}>
          <thead><tr><th className="left">{t('app.date')}</th><th className="left">{t('plan.label')}</th><th>{t('ops.amount')}</th><th className="left">{t('plan.where')}</th><th /></tr></thead>
          <tbody>
            {events.map((e) => {
              const p = pos(e.positionId)
              return (
                <tr key={e.eventId}>
                  <td className="left">{app.fmt.date(e.eventDate)}</td>
                  <td className="left">{e.label}</td>
                  <td className={num(e.amount) >= 0 ? 'gain' : 'loss'}>{app.fmt.signedMoney(e.amount, currency)}</td>
                  <td className="left muted">{p ? `${p.accountName} › ${p.assetCode}` : e.positionId ? t('plan.notInSelection') : t('plan.prorata')}</td>
                  <td>{canEdit && <button type="button" className="btn ghost small danger" onClick={() => del.mutate(e.eventId)}>{t('app.delete')}</button>}</td>
                </tr>
              )
            })}
          </tbody>
        </table>
      )}
      {canEdit && (
        <form className="row sim-row" onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
          <Field label={t('plan.label')}><input required value={f.label} placeholder={t('plan.labelPlaceholder')} onChange={(e) => setF({ ...f, label: e.target.value })} /></Field>
          <Field label={t('app.date')}><input type="date" required value={f.eventDate} onChange={(e) => setF({ ...f, eventDate: e.target.value })} /></Field>
          <InOut sign={f.sign} onChange={(sign) => setF({ ...f, sign })} />
          <Field label={t('ops.amount')}><input type="number" min="0" step="any" required value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></Field>
          <Field label={t('plan.where')}>
            <select value={f.positionId || ''} onChange={(e) => setF({ ...f, positionId: Number(e.target.value) })}>
              <option value="">{t('plan.prorata')}</option>
              {positions.map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
            </select>
          </Field>
          <button className="btn primary" style={{ alignSelf: 'end', flex: '0 0 auto' }} disabled={add.isPending}>{t('plan.addEvent')}</button>
        </form>
      )}
    </section>
  )
}
