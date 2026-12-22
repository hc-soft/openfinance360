import { useEffect, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { ExpandChart, colorAt } from '../components/Charts'
import { Field } from '../components/Ui'
import { useApp } from '../lib/app'
import { CONTRIBUTION_FREQUENCIES, simulateCompound, type CompoundPoint, type ContributionFrequency } from '../lib/compound'
import { Button } from '../components/Button'

const STORE = 'of360.compoundSimulation'
const DEFAULTS = { initial: '10000', rate: '5', years: '20', contribution: '200', frequency: 'MONTHLY' as ContributionFrequency }
const MAX_YEARS = 80
const QUICK_YEARS = [5, 10, 15, 20, 30]
const PAID = 'var(--faint)'
const INTEREST = colorAt(0)

function load(): typeof DEFAULTS {
  try { return { ...DEFAULTS, ...JSON.parse(localStorage.getItem(STORE) ?? '{}') } } catch { return DEFAULTS }
}

/** Paid in and interest stacked, year by year. */
function GrowthChart({ points, height = 280 }: { points: CompoundPoint[]; height?: number }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const data = points.map((p) => ({ ...p, interestUp: Math.max(0, p.interest), paidShown: p.paidIn + Math.min(0, p.interest) }))
  return (
    <>
      <div className="legend" style={{ marginBottom: 12 }}>
        <span><span className="swatch" style={{ background: PAID }} />{t('compound.paidIn')}</span>
        <span><span className="swatch" style={{ background: INTEREST }} />{t('compound.interest')}</span>
      </div>
      <ResponsiveContainer width="100%" height={height}>
        <AreaChart data={data} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
          <CartesianGrid vertical={false} stroke="var(--line-soft)" />
          <XAxis dataKey="year" tickLine={false} axisLine={false} minTickGap={24} tickFormatter={(y) => t('compound.yearShort', { count: Number(y) })} />
          <YAxis tickFormatter={(v) => fmt.compact(v)} tickLine={false} axisLine={false} width={56} />
          <Tooltip content={({ active, payload }) => active && payload?.length ? (
            <div className="chart-tip num">
              <p>{t('compound.afterYears', { count: payload[0].payload.year })}</p>
              <p style={{ fontWeight: 600 }}>{t('compound.value')}: {fmt.money(payload[0].payload.value)}</p>
              <p>{t('compound.paidIn')}: {fmt.money(payload[0].payload.paidIn)}</p>
              <p>{t('compound.interest')}: {fmt.signedMoney(payload[0].payload.interest)}</p>
            </div>) : null} />
          <Area type="monotone" dataKey="paidShown" stackId="1" stroke={PAID} fill={PAID} fillOpacity={0.35} strokeWidth={1} isAnimationActive={false} />
          <Area type="monotone" dataKey="interestUp" stackId="1" stroke={INTEREST} fill={INTEREST} fillOpacity={0.35} strokeWidth={1.5} isAnimationActive={false} />
        </AreaChart>
      </ResponsiveContainer>
    </>
  )
}

/**
 * Compound interest simulator: an amount, an average yearly rate, a duration and regular contributions,
 * independent of the accounts. Nothing is saved on the server; the last inputs are kept in this browser.
 */
export default function CompoundSimulator() {
  const app = useApp()
  const { fmt } = app
  const { t } = useTranslation()
  const [f, setF] = useState(load)
  useEffect(() => { localStorage.setItem(STORE, JSON.stringify(f)) }, [f])
  const set = (patch: Partial<typeof DEFAULTS>) => setF({ ...f, ...patch })
  const input = {
    initial: Math.max(0, Number(f.initial) || 0),
    ratePct: Number(f.rate) || 0,
    years: Math.min(MAX_YEARS, Math.max(1, Math.round(Number(f.years) || 0))),
    contribution: Math.max(0, Number(f.contribution) || 0),
    frequency: f.frequency,
  }
  const points = useMemo(() => simulateCompound(input), [input.initial, input.ratePct, input.years, input.contribution, input.frequency]) // eslint-disable-line react-hooks/exhaustive-deps
  const end = points[points.length - 1]
  const share = end.value > 0 ? Math.max(0, end.interest) / end.value : 0
  return (
    <>
      <header className="page-head">
        <div>
          <p className="crumb"><Link to="/projections">{t('projection.title')}</Link> › {t('compound.crumb')}</p>
          <h1>{t('compound.title')}</h1>
        </div>
        <Button icon="reset" type="button" onClick={() => setF(DEFAULTS)}>{t('compound.reset')}</Button>
      </header>
      <div className="alert" role="note">{t('compound.intro')}</div>

      <section className="card">
        <form className="projection-controls compound-controls" onSubmit={(e) => e.preventDefault()}>
          <Field label={t('compound.initial')}>
            <input type="number" min="0" step="any" inputMode="decimal" value={f.initial} onChange={(e) => set({ initial: e.target.value })} />
          </Field>
          <Field label={t('compound.rate')}>
            <input type="number" min="-50" max="50" step="0.1" inputMode="decimal" value={f.rate} onChange={(e) => set({ rate: e.target.value })} />
          </Field>
          <Field label={t('compound.contribution')}>
            <input type="number" min="0" step="any" inputMode="decimal" value={f.contribution} onChange={(e) => set({ contribution: e.target.value })} />
          </Field>
          <div>
            <p className="label small muted" style={{ margin: '0 0 6px' }}>{t('compound.frequency')}</p>
            <div role="group" className="segmented" aria-label={t('compound.frequency')}>
              {CONTRIBUTION_FREQUENCIES.map((x) => <button key={x} type="button" aria-pressed={f.frequency === x} onClick={() => set({ frequency: x })}>{t(`compound.freq.${x}`)}</button>)}
            </div>
          </div>
          <Field label={t('compound.years')}>
            <input type="number" min="1" max={MAX_YEARS} step="1" value={f.years} onChange={(e) => set({ years: e.target.value })} />
          </Field>
          <div>
            <p className="label small muted" style={{ margin: '0 0 6px' }} aria-hidden="true">&nbsp;</p>
            <div role="group" className="segmented" aria-label={t('compound.years')}>
              {QUICK_YEARS.map((y) => <button key={y} type="button" aria-pressed={input.years === y} onClick={() => set({ years: String(y) })}>{t('projection.years', { count: y })}</button>)}
            </div>
          </div>
        </form>
      </section>

      <section className="figures scenario-figures" aria-label={t('compound.result')}>
        <div>
          <p className="k">{t('compound.finalValue', { count: input.years })}</p>
          <p className="v big num" data-testid="compound-final">{fmt.money(end.value)}</p>
          <p className="s num">{t('compound.multiple', { x: new Intl.NumberFormat(app.lang, { maximumFractionDigits: 2 }).format(end.paidIn > 0 ? end.value / end.paidIn : 1) })}</p>
        </div>
        <div>
          <p className="k">{t('compound.totalPaid')}</p>
          <p className="v num">{fmt.money(end.paidIn)}</p>
          <p className="s num">{t('compound.paidSplit', { initial: fmt.money(input.initial), contributions: fmt.money(end.paidIn - input.initial) })}</p>
        </div>
        <div>
          <p className="k">{t('compound.totalInterest')}</p>
          <p className={`v num ${end.interest >= 0 ? 'gain' : 'loss'}`}>{fmt.signedMoney(end.interest)}</p>
          <p className="s num">{t('compound.interestShare', { pct: fmt.pct(share, false) })}</p>
        </div>
      </section>

      <section className="card">
        <div className="card-head">
          <h2>{t('compound.chart')}</h2>
          <div className="card-tools"><ExpandChart title={t('compound.chart')}>{(h) => <GrowthChart points={points} height={h} />}</ExpandChart></div>
        </div>
        <GrowthChart points={points} />
      </section>

      <section className="card flush">
        <div className="card-head" style={{ padding: '18px 22px 0' }}><h2>{t('compound.byYear')}</h2></div>
        <div style={{ overflowX: 'auto' }}>
          <table className="data num">
            <thead>
              <tr>
                <th className="left">{t('compound.year')}</th>
                <th>{t('compound.paidInYear')}</th><th>{t('compound.interestYear')}</th>
                <th>{t('compound.paidIn')}</th><th>{t('compound.interest')}</th><th>{t('compound.value')}</th>
              </tr>
            </thead>
            <tbody>
              {points.slice(1).map((p, i) => (
                <tr key={p.year}>
                  <td className="left">{p.year}</td>
                  <td>{fmt.money(p.paidIn - points[i].paidIn)}</td>
                  <td className={p.interest - points[i].interest >= 0 ? 'gain' : 'loss'}>{fmt.signedMoney(p.interest - points[i].interest)}</td>
                  <td>{fmt.money(p.paidIn)}</td>
                  <td>{fmt.signedMoney(p.interest)}</td>
                  <td style={{ fontWeight: 500 }}>{fmt.money(p.value)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
      <p className="small muted">{t('compound.method')}</p>
    </>
  )
}
