import { useEffect, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { useGet } from '../api/hooks'
import { PERCENTILE, SCENARIOS } from '../api/types'
import type { DcaSimulation, Frequency, GroupSeries, ProjectionPoint, ProjectionResult, Scenario, ScenarioRates } from '../api/types'
import { ExpandChart, StackedChart, colorAt } from '../components/Charts'
import { ChartZoom, RIGHT_MARGIN, Y_AXIS_WIDTH, ZoomArea, useChartZoom } from '../components/ChartZoom'
import { FREQUENCIES } from '../components/OperationTools'
import { DcaPerYear, OneOffEvents } from '../components/ProjectionPlan'
import { Collapsible, ErrorBox, Field, Loading } from '../components/Ui'
import { useApp } from '../lib/app'
import { num } from '../lib/format'
import { groupFlows, paymentsPerYear, readSims, yearFlows } from '../lib/projection'
import { CategoryFilter, SelectionFilter } from './Dashboard'
import { Button, IconButton } from '../components/Button'
import { Icon } from '../components/Icons'

const YEARS = [5, 10, 15, 20, 30]
const MAX_YEARS = 50
const scenarioKey = (s: Scenario) => s.toLowerCase() as keyof ScenarioRates

const SCENARIO_COLORS: Record<Scenario, string> = { PESSIMISTIC: 'var(--loss)', PRUDENT: 'var(--faint)', CENTRAL: 'var(--accent)', OPTIMISTIC: colorAt(1) }
/** Which wealth the figures and the chart show: gross (everything), net of loans, or without real estate. */
export type WealthView = 'GROSS' | 'NET' | 'EX_REAL_ESTATE'
const VIEWS: WealthView[] = ['GROSS', 'NET', 'EX_REAL_ESTATE']
export const valueOf = (p: ProjectionPoint | undefined, v: WealthView) =>
  p == null ? 0 : num(v === 'NET' ? (p.net ?? p.total) : v === 'EX_REAL_ESTATE' ? (p.exRealEstate ?? p.total) : p.total)
/** byClass keys that are not asset classes. */
const groupLabel = (k: string, t: (k: string) => string, label: (id: number) => string) =>
  k === 'PROPERTIES' ? t('projection.properties') : k === 'RENTAL_CASH' ? t('projection.rentalCash') : label(Number(k))
const stored = <T,>(key: string, fallback: T): T => { try { const v = localStorage.getItem(key); return v == null ? fallback : JSON.parse(v) as T } catch { return fallback } }

/** Average annualised return of a scenario, as given by the server. */
const avgOf = (r: ProjectionResult, s: Scenario) => r.averageReturns?.find((x) => x.scenario === s)?.annualReturn ?? null

/** Total per scenario, year by year: the spread from the pessimistic (P10) to the optimistic (P75) scenario. */
function ScenarioChart({ r, view = 'GROSS', height = 260 }: { r: ProjectionResult; view?: WealthView; height?: number }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const start = valueOf(r.scenarios[0].points[0], view)
  const zoom = useChartZoom(r.scenarios[0].points.map((p, i) => ({
    y: i, d: p.date, contributions: num(p.contributions) + start, baseline: r.baseline ? valueOf(r.baseline[i], view) : undefined,
    ...Object.fromEntries(r.scenarios.map((s) => [s.scenario, valueOf(s.points[i], view)])),
  } as { y: number; d: string; contributions: number; baseline?: number } & Partial<Record<Scenario, number>>)))
  const colors = SCENARIO_COLORS
  return (
    <>
      <div className="legend" style={{ marginBottom: 12 }}>
        {SCENARIOS.map((s) => {
          const avg = avgOf(r, s)
          return <span key={s}><span className="swatch" style={{ background: colors[s] }} />{t(`projection.${scenarioKey(s)}`)} <span className="muted">P{PERCENTILE[s]}{avg != null ? ` · ${t('projection.perYear', { rate: fmt.pct(avg, true) })}` : ''}</span></span>
        })}
        <span><span style={{ width: 14, borderTop: '2px dashed var(--faint)', display: 'inline-block' }} />{t('projection.paidIn')}</span>
        {r.baseline && <span><span style={{ width: 14, borderTop: '2px dotted var(--accent)', display: 'inline-block' }} />{t('dca.withoutSimulation')}</span>}
      </div>
      <ZoomArea zoom={zoom}>
        <ResponsiveContainer width="100%" height={height}>
          <LineChart data={zoom.rows} margin={{ top: 8, right: RIGHT_MARGIN, left: 0, bottom: 0 }}>
            <CartesianGrid vertical={false} stroke="var(--line-soft)" />
            <XAxis dataKey="d" tickLine={false} axisLine={false} tickFormatter={(d) => String(d).slice(0, 4)} minTickGap={24} />
            <YAxis tickFormatter={(v) => fmt.compact(v)} tickLine={false} axisLine={false} width={Y_AXIS_WIDTH} />
            <Tooltip content={({ active, payload }) => active && payload?.length ? (
              <div className="chart-tip num">
                <p>{fmt.date(String(payload[0].payload.d))} · {t('projection.inYears', { count: payload[0].payload.y })}</p>
                {SCENARIOS.map((s) => <p key={s}>{t(`projection.${scenarioKey(s)}`)}: {fmt.money(payload[0].payload[s], r.currency)}</p>)}
                <p className="muted">{t('projection.paidIn')}: {fmt.money(payload[0].payload.contributions, r.currency)}</p>
                {r.baseline && <p className="muted">{t('dca.withoutSimulation')}: {fmt.money(payload[0].payload.baseline, r.currency)}</p>}
              </div>) : null} />
            {SCENARIOS.map((s) => <Line key={s} type="monotone" dataKey={s} stroke={colors[s]} strokeWidth={s === 'CENTRAL' ? 2.25 : 1.5} dot={false} isAnimationActive={false} />)}
            <Line type="monotone" dataKey="contributions" stroke="var(--faint)" strokeDasharray="5 4" strokeWidth={1.5} dot={false} isAnimationActive={false} />
            {r.baseline && <Line type="monotone" dataKey="baseline" stroke="var(--accent)" strokeDasharray="2 3" strokeWidth={1.5} dot={false} isAnimationActive={false} />}
          </LineChart>
        </ResponsiveContainer>
      </ZoomArea>
    </>
  )
}

export default function Projections() {
  const app = useApp()
  const { t } = useTranslation()
  const [accounts, setAccounts] = useState<number[]>([])
  const [positions, setPositions] = useState<number[]>([])
  const [tags, setTags] = useState<number[]>([])
  const yearsKey = `of360.projYears.${app.workspaceId}`
  const [years, setYearsState] = useState<number>(() => stored(yearsKey, 15))
  const [yearsText, setYearsText] = useState(String(years))
  const setYears = (y: number) => {
    const v = Math.min(MAX_YEARS, Math.max(1, Math.round(y)))
    setYearsState(v); setYearsText(String(v)); localStorage.setItem(yearsKey, JSON.stringify(v))
  }
  const [withRealEstate, setWithRealEstate] = useState<boolean>(() => stored('of360.projRealEstate', true))
  useEffect(() => { localStorage.setItem('of360.projRealEstate', JSON.stringify(withRealEstate)) }, [withRealEstate])
  const [withPlan, setWithPlan] = useState<boolean>(() => stored('of360.projPlan', true))
  useEffect(() => { localStorage.setItem('of360.projPlan', JSON.stringify(withPlan)) }, [withPlan])
  const [view, setView] = useState<WealthView>(() => stored('of360.projView', 'GROSS'))
  useEffect(() => { localStorage.setItem('of360.projView', JSON.stringify(view)) }, [view])
  const [scenario, setScenario] = useState<Scenario>('CENTRAL')
  const [recurring, setRecurring] = useState(true)
  const [monthly, setMonthly] = useState({ amount: '', positionId: 0 })
  const [applied, setApplied] = useState({ amount: '', positionId: 0 })
  const simKey = `of360.dcaSims.${app.workspaceId}`
  const [sims, setSims] = useState<DcaSimulation[]>(() => readSims(localStorage.getItem(simKey)))
  const [appliedSims, setAppliedSims] = useState<DcaSimulation[]>(sims)
  useEffect(() => { localStorage.setItem(simKey, JSON.stringify(appliedSims)) }, [simKey, appliedSims])
  const validSims = appliedSims.filter((x) => x.id && Number(x.amount) > 0)
  const qs = new URLSearchParams({ years: String(years), recurring: String(recurring), realEstate: String(withRealEstate), plan: String(withPlan) })
  if (accounts.length) qs.set('accounts', accounts.join(','))
  if (positions.length) qs.set('positions', positions.join(','))
  if (tags.length) qs.set('tags', tags.join(','))
  if (Number(applied.amount) > 0 && applied.positionId) { qs.set('monthlyAmount', applied.amount); qs.set('monthlyPositionId', String(applied.positionId)) }
  validSims.forEach((x) => qs.append('dca', `${x.target}:${x.id}:${Number(x.amount)}:${x.frequency}`))
  const q = useGet<ProjectionResult>(`/projection?${qs}`)
  const r = q.data
  const cur = r?.currency
  const stacked: GroupSeries[] = useMemo(() => {
    const pts = r?.scenarios.find((s) => s.scenario === scenario)?.points ?? []
    const classes = [...new Set(pts.flatMap((p) => Object.keys(p.byClass)))]
    const last = pts[pts.length - 1]
    classes.sort((a, b) => num(last?.byClass[b]) - num(last?.byClass[a]))
    return classes.map((k) => ({ key: k, label: null, points: pts.map((p) => ({ first: p.date, second: p.byClass[k] ?? 0 })) }))
  }, [r, scenario])
  const at = (s: Scenario, h: number) => r?.scenarios.find((x) => x.scenario === s)?.points[h]
  const hasRealEstate = !!r && (r.properties?.length > 0 || r.loans?.length > 0 || r.scenarios.some((s) => s.points.some((p) => num(p.realEstate) !== 0 || num(p.debt) !== 0)))
  const shownView: WealthView = hasRealEstate ? view : 'GROSS'
  const labelOf = (k: string) => groupLabel(k, t, app.label)
  const posName = (id?: number | null) => r?.positions.find((p) => p.positionId === id)
  const assumption = (rates: ScenarioRates, s: Scenario) => rates[scenarioKey(s)] ?? rates.central
  const settingsSummary = [
    t('projection.years', { count: years }),
    recurring && t('projection.short.recurring'),
    withRealEstate && t('projection.short.realEstate'),
    withPlan && t('projection.short.plan'),
    Number(applied.amount) > 0 && applied.positionId ? t('projection.short.monthly', { amount: app.fmt.money(applied.amount, cur) }) : null,
  ].filter(Boolean).join(' · ')
  return (
    <>
      <header className="page-head">
        <div>
          <p className="crumb">{t('projection.crumb')}</p>
          <h1>{t('projection.title')}</h1>
        </div>
        <div className="toolbar">
          <Link className="btn" to="/projections/compound"><Icon.calculator />{t('compound.open')}</Link>
          <SelectionFilter accounts={accounts} positions={positions} onChange={(a, p) => { setAccounts(a); setPositions(p) }} />
          <CategoryFilter value={tags} onChange={setTags} />
        </div>
      </header>
      <div className="alert" role="note">{t('projection.disclaimer')}</div>

      <Collapsible id="proj-settings" storageKey="of360.projOpen.settings" title={t('projection.options')} summary={settingsSummary}>
        <form className="projection-controls" onSubmit={(e) => { e.preventDefault(); setApplied(monthly) }}>
          <div>
            <p className="label small muted" style={{ margin: '0 0 6px' }}>{t('projection.horizon')}</p>
            <div className="horizon-pick">
              <div role="group" className="segmented" aria-label={t('projection.horizon')}>
                {YEARS.map((y) => <button key={y} type="button" aria-pressed={years === y} onClick={() => setYears(y)}>{t('projection.years', { count: y })}</button>)}
              </div>
              <input type="number" min="1" max={MAX_YEARS} step="1" className="horizon-input" aria-label={t('projection.customHorizon')} title={t('projection.customHorizon')}
                value={yearsText} onChange={(e) => setYearsText(e.target.value)}
                onBlur={() => Number(yearsText) > 0 ? setYears(Number(yearsText)) : setYearsText(String(years))}
                onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); if (Number(yearsText) > 0) setYears(Number(yearsText)) } }} />
              <span className="small muted">{t('projection.yearsUnit')}</span>
            </div>
          </div>
          <label className="check" style={{ alignSelf: 'center' }}><input type="checkbox" checked={recurring} onChange={(e) => setRecurring(e.target.checked)} />{t('projection.recurring')}</label>
          <label className="check" style={{ alignSelf: 'center' }}><input type="checkbox" checked={withRealEstate} onChange={(e) => setWithRealEstate(e.target.checked)} />{t('projection.withRealEstate')}</label>
          <label className="check" style={{ alignSelf: 'center' }}><input type="checkbox" checked={withPlan} onChange={(e) => setWithPlan(e.target.checked)} />{t('projection.withPlan')}</label>
          <Field label={t('projection.monthlyAmount')}><input type="number" min="0" step="any" value={monthly.amount} onChange={(e) => setMonthly({ ...monthly, amount: e.target.value })} /></Field>
          <Field label={t('projection.monthlyTarget')}>
            <select value={monthly.positionId || ''} onChange={(e) => setMonthly({ ...monthly, positionId: Number(e.target.value) })}>
              <option value="">—</option>
              {(r?.positions ?? []).map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
            </select>
          </Field>
          <Button icon="check" disabled={!!monthly.amount && !monthly.positionId}>{t('app.apply')}</Button>
        </form>
      </Collapsible>

      {r && <DcaPerYear positions={r.positions} currency={r.currency} />}
      {r && <OneOffEvents positions={r.positions} currency={r.currency} />}
      <DcaSimulator result={r} sims={sims} onChange={setSims} applied={appliedSims} onApply={() => setAppliedSims(sims)} />

      <ErrorBox error={q.error} />
      {!r ? (q.isLoading ? <Loading /> : null) : r.positions.length === 0 && !hasRealEstate ? <div className="card empty">{t('dash.empty')}</div> : (
        <>
          {r.otherCurrencies.length > 0 && <div className="alert">{t('dash.otherCurrencies', { list: r.otherCurrencies.join(', ') })}</div>}
          {hasRealEstate && (
            <div className="view-pick">
              <div role="group" className="segmented" aria-label={t('projection.view')}>
                {VIEWS.map((v) => <button key={v} type="button" aria-pressed={shownView === v} onClick={() => setView(v)}>{t(`projection.views.${v}`)}</button>)}
              </div>
              <span className="small muted">{t(`projection.viewHint.${shownView}`)}</span>
            </div>
          )}
          <section className="figures scenario-figures" aria-label={t('projection.summary')}>
            <div>
              <p className="k">{t('projection.today')}{hasRealEstate ? ` · ${t(`projection.views.${shownView}`)}` : ''}</p>
              <p className="v big num">{app.fmt.money(valueOf(at('CENTRAL', 0), shownView), cur)}</p>
              {hasRealEstate && <TodaySplit p={at('CENTRAL', 0)} currency={cur} />}
            </div>
            {r.horizons.map((h) => (
              <div key={h}>
                <p className="k">{t('projection.inYears', { count: h })} · {app.fmt.date(at('CENTRAL', h)?.date, 'short')}</p>
                <p className="v num">{app.fmt.money(valueOf(at('CENTRAL', h), shownView), cur)}</p>
                <p className="s num" title={t('projection.rangeHint')}>{app.fmt.money(valueOf(at('PESSIMISTIC', h), shownView), cur)} – {app.fmt.money(valueOf(at('OPTIMISTIC', h), shownView), cur)}</p>
                {num(at('CENTRAL', h)?.contributions) !== 0 && <p className="s num">{t('projection.paidInAmount', { amount: app.fmt.signedMoney(at('CENTRAL', h)?.contributions, cur) })}</p>}
                {hasRealEstate && num(at('CENTRAL', h)?.debt) > 0 && <p className="s num">{t('projection.debtAmount', { amount: app.fmt.money(at('CENTRAL', h)?.debt, cur) })}</p>}
                {r.baseline && <p className="s num gain">{t('dca.effect', { amount: app.fmt.signedMoney(valueOf(at('CENTRAL', h), shownView) - valueOf(r.baseline[h], shownView), cur) })}</p>}
              </div>
            ))}
          </section>

          <section className="card" aria-labelledby="avg-returns">
            <div className="card-head">
              <h2 id="avg-returns">{t('projection.averageReturns')}</h2>
              <span className="small muted">{t('projection.averageReturnsOver', { count: r.years })}</span>
            </div>
            <div className="figures scenario-returns">
              {SCENARIOS.map((s) => {
                const avg = avgOf(r, s)
                return (
                  <div key={s}>
                    <p className="k"><span className="swatch" style={{ background: SCENARIO_COLORS[s] }} />{t(`projection.${scenarioKey(s)}`)} · P{PERCENTILE[s]}</p>
                    <p className={`v num ${avg == null ? '' : num(avg) >= 0 ? 'gain' : 'loss'}`}>{avg == null ? '—' : app.fmt.pct(avg, true)}</p>
                    <p className="s">{t(`projection.percentileMeaning.${s}`)}</p>
                  </div>
                )
              })}
            </div>
            <p className="small muted" style={{ margin: '10px 0 0' }}>{t('projection.averageReturnsHint')} {t('projection.percentilesHint')}</p>
          </section>

          <div className="grid-2">
            <ChartZoom>
              <section className="card">
                <div className="card-head">
                  <h2>{t('projection.scenarios')}</h2>
                  <div className="card-tools"><ExpandChart title={t('projection.scenarios')}>{(h) => <ScenarioChart r={r} view={shownView} height={h} />}</ExpandChart></div>
                </div>
                <ScenarioChart r={r} view={shownView} />
              </section>
            </ChartZoom>
            <ChartZoom>
              <section className="card">
                <div className="card-head">
                  <h2>{t('projection.byClass')}</h2>
                  <div className="card-tools">
                    <div role="group" className="segmented" aria-label={t('projection.scenario')}>
                      {SCENARIOS.map((s) => <button key={s} type="button" aria-pressed={scenario === s} onClick={() => setScenario(s)}>{t(`projection.${scenarioKey(s)}`)}</button>)}
                    </div>
                    <ExpandChart title={`${t('projection.byClass')} · ${t(`projection.${scenarioKey(scenario)}`)}`}>
                      {(h) => <StackedChart series={stacked} labelOf={labelOf} height={h} />}
                    </ExpandChart>
                  </div>
                </div>
                <StackedChart series={stacked} labelOf={labelOf} />
              </section>
            </ChartZoom>
          </div>

          <YearTable r={r} scenario={scenario} onScenario={setScenario} realEstate={hasRealEstate} />
          {hasRealEstate && <RealEstateLines r={r} scenario={scenario} />}

          <section className="card flush">
            <div className="card-head" style={{ padding: '18px 22px 0' }}>
              <h2>{t('projection.byPosition', { scenario: t(`projection.${scenarioKey(scenario)}`) })}</h2>
            </div>
            <div style={{ overflowX: 'auto' }}>
              <table className="data num">
                <thead>
                  <tr>
                    <th className="left">{t('ops.position')}</th><th>{t('dash.value')}</th><th>{t('projection.assumption')}</th>
                    {r.horizons.map((h) => <th key={h}>{t('projection.inYears', { count: h })}</th>)}
                  </tr>
                </thead>
                <tbody>
                  {r.positions.map((p) => {
                    const g = assumption(p.growth, scenario), y = assumption(p.yield, scenario)
                    return (
                      <tr key={p.positionId}>
                        <td className="left">
                          <Link to={`/assets/${p.assetId}`} style={{ color: 'inherit' }}>{p.accountName} › {p.assetCode}</Link>
                          <span className="sub">{app.label(p.assetClassId)}{p.assetTypeName ? ` · ${p.assetTypeName}` : p.customised ? '' : ` · ${t('projection.defaults')}`}</span>
                        </td>
                        <td>{app.fmt.money(p.value, cur)}</td>
                        <td className="muted">
                          {g == null ? '—' : `${app.fmt.pct(g, p.kind === 'MARKET')}${p.kind === 'RATE' ? ` ${t('projection.today').toLowerCase()}` : ''}`}
                          {y != null && num(y) > 0 && <span className="sub">{t('projection.yieldShort', { rate: app.fmt.pct(y, false) })}</span>}
                          {p.feeRate != null && num(p.feeRate) > 0 && <span className="sub">{t('projection.feesShort', { rate: app.fmt.pct(p.feeRate, false) })}</span>}
                        </td>
                        {p.atHorizons[scenario].map((v, i) => <td key={i} style={{ fontWeight: 500 }}>{app.fmt.money(v, cur)}</td>)}
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>
          </section>

          <section className="card">
            <h2 style={{ marginBottom: 12 }}>{t('projection.flows')}</h2>
            {r.flows.length === 0 ? <p className="muted">{t('projection.noFlows')}</p> : groupFlows(r.flows).map((f, i) => {
              const to = posName(f.positionId), from = posName(f.fromPositionId)
              return (
                <div key={i} className="alloc-row">
                  <span className="num" style={{ width: 110, fontWeight: 500 }}>{app.fmt.money(f.amount, cur)}{f.count > 1 && Math.round(f.lastAmount) !== Math.round(num(f.amount)) && <span className="muted" style={{ display: "block", fontSize: 12, fontWeight: 400 }}>→ {app.fmt.money(f.lastAmount, cur)}</span>}</span>
                  <span className="grow small">
                    {f.label ? `${f.label} · ` : ''}{f.source === 'EVENT' ? '' : `${t(`projection.every.${f.months}`, { defaultValue: t('projection.everyMonths', { count: f.months }) })} · `}{f.prorata ? t('plan.prorata') : <>{from ? `${from.accountName} › ${from.assetCode}` : t('projection.outside')} → {to ? `${to.accountName} › ${to.assetCode}` : f.source === 'RENT' ? t('projection.rentalCash') : t('projection.outside')}</>}
                    {' · '}{f.source === 'EVENT' ? app.fmt.date(f.next, 'short') : t('projection.from', { date: app.fmt.date(f.next, 'short') })}
                    {f.skipYears && f.skipYears.length > 0 && <span className="muted">{' · '}{t('plan.except', { years: f.skipYears.join(', ') })}</span>}
                  </span>
                  <span className="small muted">{t(`projection.flowSource.${f.source}`)}{f.until && f.source !== 'EVENT' ? ` · ${t('dca.until', { date: app.fmt.date(f.until, 'short') })}` : ''}</span>
                </div>
              )
            })}
          </section>
          <p className="small muted">{t('projection.method')}{hasRealEstate ? ` ${t('projection.methodRealEstate')}` : ''}</p>
        </>
      )}
    </>
  )
}

/**
 * DCA simulations: an amount per payment (a month, a quarter… following the frequency) on an asset class (split over its selected positions by value)
 * or on one asset (ETF, SCPI…), without creating anything; kept in this browser.
 */
function DcaSimulator({ result, sims, onChange, applied, onApply }: {
  result?: ProjectionResult; sims: DcaSimulation[]; onChange: (s: DcaSimulation[]) => void; applied: DcaSimulation[]; onApply: () => void
}) {
  const app = useApp()
  const { t } = useTranslation()
  const positions = result?.positions ?? []
  const classes = [...new Set(positions.map((p) => p.assetClassId))]
  const assets = [...new Map(positions.filter((p) => p.kind === 'MARKET').map((p) => [p.assetId, p])).values()]
  const set = (i: number, patch: Partial<DcaSimulation>) => onChange(sims.map((x, k) => (k === i ? { ...x, ...patch } : x)))
  const dirty = JSON.stringify(sims) !== JSON.stringify(applied)
  const unmatched = new Set((result?.unmatchedSimulations ?? []).map((i) => applied.filter((x) => x.id && Number(x.amount) > 0)[i]))
  const total = sims.reduce((s, x) => s + (Number(x.amount) || 0) * paymentsPerYear(x.frequency), 0)
  return (
    <Collapsible id="dca-sim" storageKey="of360.projOpen.simulation" title={t('dca.simulation')}
      summary={total > 0 ? t('dca.perYear', { amount: app.fmt.money(total, result?.currency) }) : t('plan.none')}>
      <p className="small muted" style={{ marginTop: 0 }}>{t('dca.simulationIntro')}</p>
      <form className="form" onSubmit={(e) => { e.preventDefault(); onApply() }}>
        {sims.map((x, i) => (
          <div key={i} className="row sim-row">
            <Field label={t('dca.target')} error={unmatched.has(applied[i]) && !dirty ? t('dca.unmatched') : undefined}>
              <select required value={x.id ? `${x.target}:${x.id}` : ''} onChange={(e) => { const [target, id] = e.target.value.split(':'); set(i, { target: target as DcaSimulation['target'], id: Number(id) }) }}>
                <option value="">—</option>
                <optgroup label={t('dca.byClass')}>{classes.map((c) => <option key={c} value={`CLASS:${c}`}>{app.label(c)}</option>)}</optgroup>
                {assets.length > 0 && <optgroup label={t('dca.byAsset')}>{assets.map((p) => <option key={p.assetId} value={`ASSET:${p.assetId}`}>{p.assetName} ({p.assetCode})</option>)}</optgroup>}
              </select>
            </Field>
            <Field label={t('ops.frequency')}>
              <select value={x.frequency} onChange={(e) => set(i, { frequency: e.target.value as Frequency })}>{FREQUENCIES.map((f) => <option key={f} value={f}>{t(`ops.${f}`)}</option>)}</select>
            </Field>
            <Field label={t(`dca.amountPer.${x.frequency}`)} hint={Number(x.amount) > 0 ? t('dca.perYearHint', { amount: app.fmt.money(Number(x.amount) * paymentsPerYear(x.frequency), result?.currency) }) : undefined}>
              <input type="number" min="0" step="any" required value={x.amount} onChange={(e) => set(i, { amount: e.target.value })} />
            </Field>
            <IconButton icon="trash" label={t('app.delete')} danger style={{ alignSelf: 'end', flex: '0 0 auto' }} onClick={() => onChange(sims.filter((_, k) => k !== i))} />
          </div>
        ))}
        <div className="form-actions" style={{ justifyContent: 'flex-start' }}>
          <Button icon="plus" type="button" onClick={() => onChange([...sims, { target: 'CLASS', id: 0, amount: '', frequency: 'MONTHLY' }])}>{t('dca.addSimulation')}</Button>
          {(dirty || sims.length > 0) && <Button icon="play" primary disabled={!dirty}>{t('dca.simulate')}</Button>}
        </div>
      </form>
    </Collapsible>
  )
}

/** Split of today's wealth: gross, real estate, loans, net. */
function TodaySplit({ p, currency }: { p?: ProjectionPoint; currency?: string }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  if (!p) return null
  return (
    <>
      <p className="s num">{t('projection.views.GROSS')} {fmt.money(p.total, currency)} · {t('projection.views.EX_REAL_ESTATE')} {fmt.money(p.exRealEstate, currency)}</p>
      <p className="s num">{t('projection.realEstate')} {fmt.money(p.realEstate, currency)} · {t('projection.debt')} −{fmt.money(p.debt, currency)} · {t('projection.views.NET')} {fmt.money(p.net, currency)}</p>
    </>
  )
}

/** Year by year, for one scenario: wealth without real estate, real estate, loans, gross and net, then what makes the year's change: paid in and gains. */
function YearTable({ r, scenario, onScenario, realEstate }: { r: ProjectionResult; scenario: Scenario; onScenario: (s: Scenario) => void; realEstate: boolean }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const pts = r.scenarios.find((s) => s.scenario === scenario)?.points ?? []
  const cur = r.currency
  const flows = yearFlows(pts, realEstate)
  const anyPaidIn = pts.some((p) => num(p.contributions) !== 0)
  const signed = (v: number) => Math.round(v) === 0 ? '—' : fmt.signedMoney(v, cur, 0, false)
  const tone = (v: number) => Math.round(v) === 0 ? 'muted' : v > 0 ? 'gain' : 'loss'
  return (
    <section className="card flush" aria-labelledby="year-table">
      <div className="card-head" style={{ padding: '18px 22px 0' }}>
        <h2 id="year-table">{t('projection.yearByYear', { scenario: t(`projection.${scenarioKey(scenario)}`) })}</h2>
        <div role="group" className="segmented" aria-label={t('projection.scenario')}>
          {SCENARIOS.map((s) => <button key={s} type="button" aria-pressed={scenario === s} onClick={() => onScenario(s)}>{t(`projection.${scenarioKey(s)}`)}</button>)}
        </div>
      </div>
      <div style={{ overflowX: 'auto', maxHeight: 460 }}>
        <table className="data num">
          <thead>
            <tr>
              <th className="left">{t('compound.year')}</th>
              {realEstate && <th>{t('projection.views.EX_REAL_ESTATE')}</th>}
              {realEstate && <th>{t('projection.realEstate')}</th>}
              <th>{realEstate ? t('projection.views.GROSS') : t('dash.value')}</th>
              {realEstate && <th>{t('projection.debt')}</th>}
              {realEstate && <th>{t('projection.views.NET')}</th>}
              <th title={t('projection.yearPaidInHint')}>{t('projection.yearPaidIn')}</th>
              <th title={t('projection.yearGainsHint')}>{t('projection.yearGains')}</th>
              <th title={t('projection.yearChangeHint')}>{t('projection.change')}</th>
            </tr>
          </thead>
          <tbody>
            {pts.map((p, i) => {
              const y = flows[i]
              return (
                <tr key={p.date}>
                  <td className="left">{p.date.slice(0, 4)}<span className="sub">{i === 0 ? t('projection.today') : t('projection.inYears', { count: i })}</span></td>
                  {realEstate && <td>{fmt.money(p.exRealEstate, cur)}</td>}
                  {realEstate && <td>{fmt.money(p.realEstate, cur)}</td>}
                  <td style={{ fontWeight: realEstate ? 400 : 500 }}>{fmt.money(p.total, cur)}</td>
                  {realEstate && <td className={num(p.debt) > 0 ? 'loss' : 'muted'}>{num(p.debt) > 0 ? `−${fmt.money(p.debt, cur)}` : '—'}</td>}
                  {realEstate && <td style={{ fontWeight: 500 }}>{fmt.money(p.net, cur)}</td>}
                  <td className="muted">
                    {y ? signed(y.paidIn) : '—'}
                    {y && anyPaidIn && <span className="sub">{t('projection.cumulative', { amount: fmt.signedMoney(p.contributions, cur, 0, false) })}</span>}
                  </td>
                  <td className={y ? tone(y.gains) : 'muted'}>{y ? signed(y.gains) : '—'}</td>
                  <td className={y ? tone(y.change) : 'muted'}>{y ? signed(y.change) : '—'}</td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
      <p className="small muted" style={{ margin: 0, padding: '12px 22px 18px' }}>{t(realEstate ? 'projection.yearHintRealEstate' : 'projection.yearHint')}</p>
    </section>
  )
}

/** Properties (share held) and loans (capital due) at each horizon. */
function RealEstateLines({ r, scenario }: { r: ProjectionResult; scenario: Scenario }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const cur = r.currency
  return (
    <section className="card flush" aria-labelledby="re-lines">
      <div className="card-head" style={{ padding: '18px 22px 0' }}>
        <h2 id="re-lines">{t('projection.realEstateAndLoans', { scenario: t(`projection.${scenarioKey(scenario)}`) })}</h2>
        <Link className="btn small" to="/real-estate"><Icon.edit />{t('projection.editRealEstate')}</Link>
      </div>
      <div style={{ overflowX: 'auto' }}>
        <table className="data num">
          <thead>
            <tr>
              <th className="left">{t('realEstate.name')}</th><th>{t('projection.today')}</th><th>{t('projection.assumption')}</th>
              {r.horizons.map((h) => <th key={h}>{t('projection.inYears', { count: h })}</th>)}
            </tr>
          </thead>
          <tbody>
            {r.properties.map((p) => {
              const g = p.growth[scenarioKey(scenario)] ?? p.growth.central
              return (
                <tr key={`p${p.propertyId}`}>
                  <td className="left"><Link to={`/real-estate?property=${p.propertyId}`} style={{ color: 'inherit' }}>{p.name}</Link>
                    <span className="sub">{t(`realEstate.usages.${p.usage}`)}{num(p.ownershipPct) !== 100 ? ` · ${t('realEstate.share', { pct: num(p.ownershipPct) })}` : ''}</span></td>
                  <td>{fmt.money(p.value, cur)}</td>
                  <td className="muted">{g == null ? '—' : fmt.pct(g, true)}
                    {p.yearlyNetIncome != null && <span className="sub">{t('projection.netRent', { amount: fmt.money(p.yearlyNetIncome, cur) })}</span>}</td>
                  {p.atHorizons[scenario].map((v, i) => <td key={i} style={{ fontWeight: 500 }}>{fmt.money(v, cur)}</td>)}
                </tr>
              )
            })}
            {r.loans.map((l) => (
              <tr key={`l${l.loanId}`}>
                <td className="left"><Link to={`/real-estate?loan=${l.loanId}`} style={{ color: 'inherit' }}>{l.name}</Link>
                  <span className="sub">{t(`loans.kinds.${l.kind}`)}{l.endDate ? ` · ${t('loans.endsOn', { date: fmt.date(l.endDate, 'short') })}` : ''}</span></td>
                <td className="loss">−{fmt.money(l.balance, cur)}</td>
                <td className="muted">{num(l.monthlyPayment) > 0 ? t('projection.perMonth', { amount: fmt.money(l.monthlyPayment, cur) }) : '—'}</td>
                {l.atHorizons.map((v, i) => <td key={i} className={num(v) > 0 ? 'loss' : 'muted'}>{num(v) > 0 ? `−${fmt.money(v, cur)}` : '—'}</td>)}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
}
