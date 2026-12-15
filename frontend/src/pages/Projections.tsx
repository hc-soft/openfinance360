import { useEffect, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { useGet } from '../api/hooks'
import { PERCENTILE, SCENARIOS } from '../api/types'
import type { DcaSimulation, Frequency, GroupSeries, ProjectionResult, Scenario, ScenarioRates } from '../api/types'
import { ExpandChart, StackedChart, colorAt } from '../components/Charts'
import { FREQUENCIES } from '../components/OperationTools'
import { ErrorBox, Field, Loading } from '../components/Ui'
import { useApp } from '../lib/app'
import { num } from '../lib/format'
import { CategoryFilter, SelectionFilter } from './Dashboard'

const YEARS = [5, 10, 15, 20, 30]
const scenarioKey = (s: Scenario) => s.toLowerCase() as keyof ScenarioRates

const SCENARIO_COLORS: Record<Scenario, string> = { PESSIMISTIC: 'var(--loss)', PRUDENT: 'var(--faint)', CENTRAL: 'var(--accent)', OPTIMISTIC: colorAt(1) }
/** Average annualised return of a scenario, as given by the server. */
const avgOf = (r: ProjectionResult, s: Scenario) => r.averageReturns?.find((x) => x.scenario === s)?.annualReturn ?? null

/** Total per scenario, year by year: the spread from the pessimistic (P10) to the optimistic (P75) scenario. */
function ScenarioChart({ r, height = 260 }: { r: ProjectionResult; height?: number }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const data = r.scenarios[0].points.map((p, i) => ({
    y: i, d: p.date, contributions: num(p.contributions) + num(r.startValue), baseline: r.baseline ? num(r.baseline[i]?.total) : undefined,
    ...Object.fromEntries(r.scenarios.map((s) => [s.scenario, num(s.points[i].total)])),
  }))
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
      <ResponsiveContainer width="100%" height={height}>
        <LineChart data={data} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
          <CartesianGrid vertical={false} stroke="var(--line-soft)" />
          <XAxis dataKey="d" tickLine={false} axisLine={false} tickFormatter={(d) => String(d).slice(0, 4)} minTickGap={24} />
          <YAxis tickFormatter={(v) => fmt.compact(v)} tickLine={false} axisLine={false} width={56} />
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
    </>
  )
}

export default function Projections() {
  const app = useApp()
  const { t } = useTranslation()
  const [accounts, setAccounts] = useState<number[]>([])
  const [positions, setPositions] = useState<number[]>([])
  const [tags, setTags] = useState<number[]>([])
  const [years, setYears] = useState(15)
  const [scenario, setScenario] = useState<Scenario>('CENTRAL')
  const [recurring, setRecurring] = useState(true)
  const [monthly, setMonthly] = useState({ amount: '', positionId: 0 })
  const [applied, setApplied] = useState({ amount: '', positionId: 0 })
  const simKey = `of360.dcaSims.${app.workspaceId}`
  const [sims, setSims] = useState<DcaSimulation[]>(() => { try { return JSON.parse(localStorage.getItem(simKey) ?? '[]') } catch { return [] } })
  const [appliedSims, setAppliedSims] = useState<DcaSimulation[]>(sims)
  useEffect(() => { localStorage.setItem(simKey, JSON.stringify(appliedSims)) }, [simKey, appliedSims])
  const validSims = appliedSims.filter((x) => x.id && Number(x.yearlyAmount) > 0)
  const qs = new URLSearchParams({ years: String(years), recurring: String(recurring) })
  if (accounts.length) qs.set('accounts', accounts.join(','))
  if (positions.length) qs.set('positions', positions.join(','))
  if (tags.length) qs.set('tags', tags.join(','))
  if (Number(applied.amount) > 0 && applied.positionId) { qs.set('monthlyAmount', applied.amount); qs.set('monthlyPositionId', String(applied.positionId)) }
  validSims.forEach((x) => qs.append('dca', `${x.target}:${x.id}:${Number(x.yearlyAmount)}:${x.frequency}`))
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
  const posName = (id?: number | null) => r?.positions.find((p) => p.positionId === id)
  const assumption = (rates: ScenarioRates, s: Scenario) => rates[scenarioKey(s)] ?? rates.central
  return (
    <>
      <header className="page-head">
        <div>
          <p className="crumb">{t('projection.crumb')}</p>
          <h1>{t('projection.title')}</h1>
        </div>
        <div className="toolbar">
          <Link className="btn" to="/projections/compound">{t('compound.open')}</Link>
          <SelectionFilter accounts={accounts} positions={positions} onChange={(a, p) => { setAccounts(a); setPositions(p) }} />
          <CategoryFilter value={tags} onChange={setTags} />
        </div>
      </header>
      <div className="alert" role="note">{t('projection.disclaimer')}</div>

      <section className="card">
        <form className="projection-controls" onSubmit={(e) => { e.preventDefault(); setApplied(monthly) }}>
          <div>
            <p className="label small muted" style={{ margin: '0 0 6px' }}>{t('projection.horizon')}</p>
            <div role="group" className="segmented" aria-label={t('projection.horizon')}>
              {YEARS.map((y) => <button key={y} type="button" aria-pressed={years === y} onClick={() => setYears(y)}>{t('projection.years', { count: y })}</button>)}
            </div>
          </div>
          <label className="check" style={{ alignSelf: 'center' }}><input type="checkbox" checked={recurring} onChange={(e) => setRecurring(e.target.checked)} />{t('projection.recurring')}</label>
          <Field label={t('projection.monthlyAmount')}><input type="number" min="0" step="any" value={monthly.amount} onChange={(e) => setMonthly({ ...monthly, amount: e.target.value })} /></Field>
          <Field label={t('projection.monthlyTarget')}>
            <select value={monthly.positionId || ''} onChange={(e) => setMonthly({ ...monthly, positionId: Number(e.target.value) })}>
              <option value="">—</option>
              {(r?.positions ?? []).map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
            </select>
          </Field>
          <button className="btn" disabled={!!monthly.amount && !monthly.positionId}>{t('app.apply')}</button>
        </form>
      </section>

      <DcaSimulator result={r} sims={sims} onChange={setSims} applied={appliedSims} onApply={() => setAppliedSims(sims)} />

      <ErrorBox error={q.error} />
      {!r ? (q.isLoading ? <Loading /> : null) : r.positions.length === 0 ? <div className="card empty">{t('dash.empty')}</div> : (
        <>
          {r.otherCurrencies.length > 0 && <div className="alert">{t('dash.otherCurrencies', { list: r.otherCurrencies.join(', ') })}</div>}
          <section className="figures scenario-figures" aria-label={t('projection.summary')}>
            <div><p className="k">{t('projection.today')}</p><p className="v big num">{app.fmt.money(r.startValue, cur)}</p></div>
            {r.horizons.map((h) => (
              <div key={h}>
                <p className="k">{t('projection.inYears', { count: h })} · {app.fmt.date(at('CENTRAL', h)?.date, 'short')}</p>
                <p className="v num">{app.fmt.money(at('CENTRAL', h)?.total, cur)}</p>
                <p className="s num" title={t('projection.rangeHint')}>{app.fmt.money(at('PESSIMISTIC', h)?.total, cur)} – {app.fmt.money(at('OPTIMISTIC', h)?.total, cur)}</p>
                {num(at('CENTRAL', h)?.contributions) !== 0 && <p className="s num">{t('projection.paidInAmount', { amount: app.fmt.signedMoney(at('CENTRAL', h)?.contributions, cur) })}</p>}
                {r.baseline && <p className="s num gain">{t('dca.effect', { amount: app.fmt.signedMoney(num(at('CENTRAL', h)?.total) - num(r.baseline[h]?.total), cur) })}</p>}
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
            <section className="card">
              <div className="card-head">
                <h2>{t('projection.scenarios')}</h2>
                <div className="card-tools"><ExpandChart title={t('projection.scenarios')}>{(h) => <ScenarioChart r={r} height={h} />}</ExpandChart></div>
              </div>
              <ScenarioChart r={r} />
            </section>
            <section className="card">
              <div className="card-head">
                <h2>{t('projection.byClass')}</h2>
                <div className="card-tools">
                  <div role="group" className="segmented" aria-label={t('projection.scenario')}>
                    {SCENARIOS.map((s) => <button key={s} type="button" aria-pressed={scenario === s} onClick={() => setScenario(s)}>{t(`projection.${scenarioKey(s)}`)}</button>)}
                  </div>
                  <ExpandChart title={`${t('projection.byClass')} · ${t(`projection.${scenarioKey(scenario)}`)}`}>
                    {(h) => <StackedChart series={stacked} labelOf={(k) => app.label(Number(k))} height={h} />}
                  </ExpandChart>
                </div>
              </div>
              <StackedChart series={stacked} labelOf={(k) => app.label(Number(k))} />
            </section>
          </div>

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
            {r.flows.length === 0 ? <p className="muted">{t('projection.noFlows')}</p> : r.flows.map((f, i) => {
              const to = posName(f.positionId), from = posName(f.fromPositionId)
              return (
                <div key={i} className="alloc-row">
                  <span className="num" style={{ width: 110, fontWeight: 500 }}>{app.fmt.money(f.amount, cur)}</span>
                  <span className="grow small">
                    {t(`projection.every.${f.months}`, { defaultValue: t('projection.everyMonths', { count: f.months }) })} · {from ? `${from.accountName} › ${from.assetCode}` : t('projection.outside')} → {to ? `${to.accountName} › ${to.assetCode}` : t('projection.outside')}
                    {' · '}{t('projection.from', { date: app.fmt.date(f.next, 'short') })}
                  </span>
                  <span className="small muted">{t(`projection.flowSource.${f.source}`)}{f.until ? ` · ${t('dca.until', { date: app.fmt.date(f.until, 'short') })}` : ''}</span>
                </div>
              )
            })}
          </section>
          <p className="small muted">{t('projection.method')}</p>
        </>
      )}
    </>
  )
}

/**
 * DCA simulations: a yearly amount paid in on an asset class (split over its selected positions by value)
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
  const unmatched = new Set((result?.unmatchedSimulations ?? []).map((i) => applied.filter((x) => x.id && Number(x.yearlyAmount) > 0)[i]))
  const total = sims.reduce((s, x) => s + (Number(x.yearlyAmount) || 0), 0)
  return (
    <section className="card" aria-labelledby="dca-sim">
      <div className="card-head">
        <h2 id="dca-sim">{t('dca.simulation')}</h2>
        {total > 0 && <span className="small muted num">{t('dca.perYear', { amount: app.fmt.money(total, result?.currency) })}</span>}
      </div>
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
            <Field label={t('dca.yearlyAmount')}><input type="number" min="0" step="any" required value={x.yearlyAmount} onChange={(e) => set(i, { yearlyAmount: e.target.value })} /></Field>
            <Field label={t('ops.frequency')}>
              <select value={x.frequency} onChange={(e) => set(i, { frequency: e.target.value as Frequency })}>{FREQUENCIES.map((f) => <option key={f} value={f}>{t(`ops.${f}`)}</option>)}</select>
            </Field>
            <button type="button" className="btn ghost small danger" style={{ alignSelf: 'end', flex: '0 0 auto' }} onClick={() => onChange(sims.filter((_, k) => k !== i))}>{t('app.delete')}</button>
          </div>
        ))}
        <div className="form-actions" style={{ justifyContent: 'flex-start' }}>
          <button type="button" className="btn" onClick={() => onChange([...sims, { target: 'CLASS', id: 0, yearlyAmount: '', frequency: 'MONTHLY' }])}>{t('dca.addSimulation')}</button>
          {(dirty || sims.length > 0) && <button className="btn primary" disabled={!dirty}>{t('dca.simulate')}</button>}
        </div>
      </form>
    </section>
  )
}
