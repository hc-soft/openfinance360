import { useEffect, useState, type RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Asset, AssetProjection, HistoricalReturn, ScenarioRates } from '../api/types'
import { useApp } from '../lib/app'
import { num } from '../lib/format'
import { ErrorBox, Field } from './Ui'
import { Button, IconButton } from './Button'

const SCENARIOS = ['pessimistic', 'prudent', 'central', 'optimistic'] as const
const PCT: Record<Key, number> = { pessimistic: 10, prudent: 25, central: 50, optimistic: 75 }
type Key = (typeof SCENARIOS)[number]
type Draft = Record<Key, string>

/** Fraction → percent text with at most 2 decimals ('' when not set). */
const toPct = (v: unknown) => (v == null || v === '' ? '' : String(Math.round(num(v as number) * 10000) / 100))
const draftOf = (own: ScenarioRates, def: ScenarioRates): Draft =>
  Object.fromEntries(SCENARIOS.map((k) => [k, toPct(own[k] ?? def[k])])) as Draft
/** Percent text → fraction; a value equal to the default is sent as null so that it keeps following the default. */
const fromDraft = (d: Draft, def: ScenarioRates): ScenarioRates =>
  Object.fromEntries(SCENARIOS.map((k) => {
    if (d[k].trim() === '') return [k, null]
    const f = Number(d[k]) / 100
    return [k, def[k] != null && Math.abs(f - num(def[k])) < 1e-9 ? null : f]
  })) as ScenarioRates

function ScenarioRow({ label, hint, value, defaults, onChange, disabled, inherited }: {
  label: string; hint?: string; value: Draft; defaults: ScenarioRates; onChange: (d: Draft) => void; disabled: boolean; inherited?: boolean
}) {
  const { t } = useTranslation()
  return (
    <fieldset className="scenario-row">
      <legend>{label}</legend>
      <div className="row">
        {SCENARIOS.map((k) => (
          <Field key={k} label={`${t(`projection.${k}`)} · P${PCT[k]}`} hint={defaults[k] != null ? t(inherited ? 'assetTypes.inheritedValue' : 'projection.defaultValue', { value: toPct(defaults[k]) }) : undefined}>
            <input type="number" step="any" inputMode="decimal" value={value[k]} disabled={disabled} placeholder={toPct(defaults[k])}
              onChange={(e) => onChange({ ...value, [k]: e.target.value })} aria-label={`${label} · ${t(`projection.${k}`)}`} />
          </Field>
        ))}
      </div>
      {hint && <p className="small muted" style={{ margin: '4px 0 0' }}>{hint}</p>}
      <p className="small muted" style={{ margin: '4px 0 0' }}>{t('projection.percentilesHint')}</p>
    </fieldset>
  )
}

/**
 * Projection assumptions of an asset or of an asset type: dated rates and a long-term rate for balances
 * (livrets, euro funds); yearly price change and distribution for market assets (ETF, SCPI). An asset
 * follows its type for every value it leaves empty, and the type follows the class defaults.
 */
export function ProjectionSettings({ asset, assetTypeId, classCode, embedded, saveRef }: {
  asset?: Asset; assetTypeId?: number; classCode?: string; embedded?: boolean
  /** Receives the save of the assumptions, for a dialog whose own Save button covers them (no Save button here then). */ saveRef?: RefObject<(() => Promise<unknown>) | null>
}) {
  const app = useApp()
  const { t } = useTranslation()
  const canEdit = app.permissions?.role !== 'READER'
  const base = asset ? `/assets/${asset.assetId}/projection` : `/asset-types/${assetTypeId}/projection`
  const assetClassCode = asset?.assetClassCode ?? classCode
  const q = useGet<AssetProjection>(base)
  const p = q.data
  const [growth, setGrowth] = useState<Draft | null>(null)
  const [yld, setYld] = useState<Draft | null>(null)
  const [comment, setComment] = useState('')
  const [rate, setRate] = useState({ annualRate: '', effectiveDate: '', endDate: '', comment: '' })
  const [historyOn, setHistoryOn] = useState(false)
  useEffect(() => {
    if (!p) return
    setGrowth(draftOf(p.growth, p.defaultGrowth))
    setYld(draftOf(p.yield, p.defaultYield))
    setComment(p.comment ?? '')
  }, [p])
  const put = () => api('PUT', base, {
    growth: fromDraft(growth!, p!.defaultGrowth), yield: fromDraft(yld!, p!.defaultYield), comment: comment || null,
  })
  const save = useWrite(put)
  useEffect(() => { if (saveRef) saveRef.current = p && growth && yld ? put : null })
  const addRate = useWrite(() => api('POST', `${base}/rates`, {
    annualRate: Number(rate.annualRate) / 100, effectiveDate: rate.effectiveDate, endDate: rate.endDate || null, comment: rate.comment || null,
  }), () => setRate({ annualRate: '', effectiveDate: '', endDate: '', comment: '' }))
  const delRate = useWrite((id: number) => api('DELETE', `${base}/rates/${id}`))
  const hist = useGet<HistoricalReturn>(historyOn && asset ? `${base}/history` : null)
  if (!p || !growth || !yld) return null
  const market = p.kind === 'MARKET'
  const showYield = market && (assetClassCode === 'SCPI' || SCENARIOS.some((k) => p.yield[k] != null || p.defaultYield[k] != null) || yld.central !== '')
  const reset = () => { setGrowth(draftOf({}, p.defaultGrowth)); setYld(draftOf({}, p.defaultYield)) }
  const typed = asset && p.assetTypeId != null
  return (
    <section className={embedded ? undefined : 'card'} aria-labelledby={embedded ? undefined : 'projection-settings'}>
      {!embedded && (
        <div className="card-head">
          <h2 id="projection-settings">{t('projection.settings')}</h2>
          <span className="small muted">{t(market ? 'projection.kindMarket' : 'projection.kindRate')}</span>
        </div>
      )}
      {typed ? (
        <div className="alert" role="note" style={{ marginTop: 0 }}>
          {t('assetTypes.follows', { name: p.assetTypeName })} <Link to={`/lists/asset-types?open=${p.assetTypeId}`} style={{ color: 'var(--accent)' }}>{t('assetTypes.editType')}</Link>
        </div>
      ) : (
        <p className="small muted" style={{ marginTop: 0 }}>{t(asset ? (market ? 'projection.marketIntro' : 'projection.rateIntro') : (market ? 'assetTypes.marketIntro' : 'assetTypes.rateIntro'))}
          {asset && <> {t('assetTypes.noTypeHint')}</>}</p>
      )}
      <ErrorBox error={save.error ?? addRate.error ?? delRate.error} />

      {!market && (
        <div style={{ marginBottom: 18 }}>
          <h3 className="section-title">{t('projection.datedRates')}</h3>
          {p.rates.length === 0 && p.typeRates?.length === 0 && <p className="muted small">{t(asset ? 'projection.noDatedRates' : 'assetTypes.noDatedRates')}</p>}
          {[...(p.typeRates ?? [])].reverse().map((r) => (
            <div key={`type-${r.projectionRateId}`} className="alloc-row">
              <span className="num" style={{ width: 70, fontWeight: 500 }}>{app.fmt.pct(r.annualRate, false)}</span>
              <span className="grow small">{app.fmt.date(r.effectiveDate)}{r.endDate ? ` → ${app.fmt.date(r.endDate)}` : ''}{r.comment ? ` · ${r.comment}` : ''}</span>
              <span className="small muted">{t('assetTypes.fromType', { name: p.assetTypeName })}</span>
            </div>
          ))}
          {[...p.rates].reverse().map((r) => (
            <div key={r.projectionRateId} className="alloc-row">
              <span className="num" style={{ width: 70, fontWeight: 500 }}>{app.fmt.pct(r.annualRate, false)}</span>
              <span className="grow small">{app.fmt.date(r.effectiveDate)}{r.endDate ? ` → ${app.fmt.date(r.endDate)}` : ''}{r.comment ? ` · ${r.comment}` : ''}</span>
              {canEdit && <IconButton icon="trash" label={t('app.delete')} danger onClick={() => delRate.mutate(r.projectionRateId)} />}
            </div>
          ))}
          {canEdit && (
            <form className="form" style={{ marginTop: 12 }} onSubmit={(e) => { e.preventDefault(); addRate.mutate(undefined) }}>
              <div className="row">
                <Field label={t('positions.annualRate')}><input type="number" step="any" required value={rate.annualRate} onChange={(e) => setRate({ ...rate, annualRate: e.target.value })} /></Field>
                <Field label={t('positions.effectiveDate')}><input type="date" required value={rate.effectiveDate} onChange={(e) => setRate({ ...rate, effectiveDate: e.target.value })} /></Field>
                <Field label={t('positions.endDate')}><input type="date" value={rate.endDate} onChange={(e) => setRate({ ...rate, endDate: e.target.value })} /></Field>
              </div>
              <Field label={t('app.comment')}><input value={rate.comment} onChange={(e) => setRate({ ...rate, comment: e.target.value })} /></Field>
              <div className="form-actions"><Button icon="plus" disabled={addRate.isPending}>{t('positions.addRate')}</Button></div>
            </form>
          )}
          <p className="small muted">{t('projection.datedRatesHint')}</p>
        </div>
      )}

      <form className="form" onSubmit={(e) => { e.preventDefault(); if (!saveRef) save.mutate(undefined) }}>
        <ScenarioRow label={t(market ? 'projection.growth' : 'projection.longTermRate')} hint={t(market ? 'projection.growthHint' : 'projection.longTermHint')}
          value={growth} defaults={p.defaultGrowth} onChange={setGrowth} disabled={!canEdit} inherited={!!typed} />
        {market && (showYield ? (
          <ScenarioRow label={t('projection.yield')} hint={t('projection.yieldHint')} value={yld} defaults={p.defaultYield} onChange={setYld} disabled={!canEdit} inherited={!!typed} />
        ) : canEdit && <Button icon="plus" ghost small type="button" style={{ alignSelf: 'start' }} onClick={() => setYld({ ...yld, central: '0' })}>{t('projection.addYield')}</Button>)}
        {market && asset && (
          <div className="history-box">
            {!historyOn && <Button icon="calculator" small type="button" onClick={() => setHistoryOn(true)}>{t('projection.computeHistory')}</Button>}
            {hist.isLoading && <span className="small muted">{t('app.loading')}</span>}
            <ErrorBox error={hist.error} />
            {hist.data && (
              <p className="small" style={{ margin: 0 }}>
                {t('projection.historyResult', {
                  rate: app.fmt.pct(hist.data.annualReturn), years: app.fmt.number(hist.data.years, 1),
                  from: app.fmt.date(hist.data.from), to: app.fmt.date(hist.data.to), source: t(`projection.source.${hist.data.source}`, { defaultValue: hist.data.source }),
                })}
                {canEdit && <> <Button icon="check" ghost small type="button" onClick={() => setGrowth({ ...growth, central: toPct(hist.data!.annualReturn) })}>{t('projection.useAsCentral')}</Button></>}
              </p>
            )}
            <p className="small muted" style={{ margin: '6px 0 0' }}>{t('projection.historyHint')}</p>
          </div>
        )}
        <Field label={t('projection.sourceNote')}><input value={comment} disabled={!canEdit} placeholder={t('projection.sourceNotePlaceholder')} onChange={(e) => setComment(e.target.value)} /></Field>
        {canEdit && (
          <div className="form-actions">
            <Button icon="reset" type="button" onClick={reset}>{t('projection.resetDefaults')}</Button>
            {!saveRef && <Button icon="check" primary disabled={save.isPending}>{t('app.save')}</Button>}
          </div>
        )}
        {save.isSuccess && <p className="small muted" role="status">{t('projection.saved')}</p>}
      </form>
    </section>
  )
}
