import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { PERIODS, type GlobalDashboard } from '../api/types'
import { useApp } from '../lib/app'
import { num, tone } from '../lib/format'
import { usePeriodLabel } from './Layout'
import { AllocationDonut, AllocationList, ExpandChart, GainBars, PositionBars, StackedChart, ValueChart, ValueLegend } from './Charts'

export function KeyFigures({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const period = usePeriodLabel()
  const s = d.summary
  return (
    <section aria-label={t('dash.totalValue')} className="figures">
      <div><p className="k">{t('dash.totalValue')}</p><p className="v big num">{fmt.money(s.value, s.currency)}</p></div>
      <div><p className="k">{t('dash.netDeposits')}</p><p className="v num">{fmt.money(s.netDeposits, s.currency)}</p></div>
      <div>
        <p className="k">{t('dash.gainPeriod', { period })}</p>
        <p className={`v num ${tone(s.periodGain.gain)}`}>{fmt.signedMoney(s.periodGain.gain, s.currency)}</p>
        <p className={`s num ${tone(s.periodGain.pct)}`}>{fmt.pct(s.periodGain.pct)}</p>
      </div>
      <div>
        <p className="k">{t('dash.twr', { period })}</p>
        <p className={`v num ${tone(s.periodGain.twr)}`}>{fmt.pct(s.periodGain.twr)}</p>
        <p className="s muted">{t('dash.twrHint')}</p>
      </div>
      <div>
        <p className="k">{t('dash.totalGain')}</p>
        <p className={`v num ${tone(s.totalGain)}`}>{fmt.signedMoney(s.totalGain, s.currency)}</p>
        <p className={`s num ${tone(s.totalGainPct)}`}>{fmt.pct(s.totalGainPct)}</p>
      </div>
      {num(s.estimatedInterest) > 0 && (
        <div>
          <p className="k">{t('dash.interest')}</p>
          <p className="v num">{fmt.money(s.estimatedInterest, s.currency)}</p>
          <p className="s muted num">{t('dash.interestNet', { amount: fmt.money(s.estimatedInterestNet, s.currency) })}</p>
        </div>
      )}
    </section>
  )
}

export function Notices({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const s = d.summary
  return (
    <>
      {s.pendingRecompute > 0 && <div className="alert" role="status">{t('dash.recomputing')}</div>}
      {s.priceWarnings.length > 0 && <div className="alert warn">{t('dash.priceWarnings', { list: s.priceWarnings.join(', ') })}</div>}
      {s.otherCurrencies.length > 0 && <div className="alert">{t('dash.otherCurrencies', { list: s.otherCurrencies.join(', ') })}</div>}
    </>
  )
}

export function ValueCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  return (
    <section className="card">
      <div className="card-head">
        <h2>{t('dash.evolution')}</h2>
        <div className="card-tools">
          <ValueLegend />
          <ExpandChart title={t('dash.evolution')} zeroToggle>
            {(h) => <><div style={{ marginBottom: 12 }}><ValueLegend /></div><ValueChart points={d.series} height={h} /></>}
          </ExpandChart>
        </div>
      </div>
      <ValueChart points={d.series} />
    </section>
  )
}

export function GainsStrip({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  return (
    <section aria-label={t('dash.gainsByPeriod')} className="card flush">
      <div className="gains-strip">
        {PERIODS.map((p) => {
          const g = d.summary.gainsByPeriod[p]
          return (
            <div key={p}>
              <p className="k">{t(`period.long.${p}`).replace(/^./, (c) => c.toUpperCase())}</p>
              <p className={`v num ${tone(g?.gain)}`}>{fmt.signedMoney(g?.gain)}</p>
              <p className={`small num ${tone(g?.twr)}`}>{fmt.pct(g?.twr)}</p>
            </div>
          )
        })}
      </div>
    </section>
  )
}

export function GainByClassCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const app = useApp()
  const period = usePeriodLabel()
  const labelOf = (k: string) => app.label(app.byCode('ASSET_CLASS', k)) || k
  return (
    <section className="card">
      <div className="card-head">
        <h2>{t('dash.gainByClass')}</h2>
        <div className="card-tools">
          <span className="small muted">{period}</span>
          <ExpandChart title={`${t('dash.gainByClass')} · ${period}`}>{(h) => <StackedChart series={d.gainByClass} stacked={false} labelOf={labelOf} height={h} />}</ExpandChart>
        </div>
      </div>
      <StackedChart series={d.gainByClass} stacked={false} labelOf={labelOf} />
    </section>
  )
}

export function AllocationCard({ d, by }: { d: GlobalDashboard; by: 'class' | 'account' }) {
  const { t } = useTranslation()
  const app = useApp()
  const items = by === 'class' ? d.allocationByClass : d.allocationByAccount
  return (
    <section className="card">
      <h2 style={{ marginBottom: 18 }}>{by === 'class' ? t('dash.byClass') : t('dash.byAccount')}</h2>
      {by === 'class'
        ? <AllocationDonut items={items} labelOf={(a) => app.label(a.id) || a.key} />
        : <AllocationList items={items} labelOf={(a) => a.key} />}
    </section>
  )
}

/** Allocation over the values of one category (purpose, risk level…), with a tab per category. */
export function CategoryAllocationCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const app = useApp()
  const dims = (app.lists.TAG_DIMENSION ?? []).filter((x) => x.active)
  const available = dims.filter((x) => d.allocationByCategory?.some((c) => c.dimensionId === x.listValueId))
  const [picked, setPicked] = useState<string>('')
  const current = available.find((x) => String(x.listValueId) === picked) ?? available[0]
  const items = d.allocationByCategory?.find((c) => c.dimensionId === current?.listValueId)?.items ?? []
  const allUntagged = items.every((a) => a.id == null)
  return (
    <section className="card">
      <div className="card-head">
        <h2>{t('dash.byCategory')}</h2>
        {available.length > 1 && (
          <div role="group" className="segmented" aria-label={t('filter.categories')}>
            {available.map((x) => (
              <button key={x.listValueId} type="button" aria-pressed={x === current} onClick={() => setPicked(String(x.listValueId))}>{app.label(x)}</button>
            ))}
          </div>
        )}
      </div>
      {!current || allUntagged ? <p className="muted small">{t('dash.noCategories')}</p> : (
        <>
          {available.length === 1 && <p className="small muted" style={{ margin: '0 0 12px' }}>{app.label(current)}</p>}
          <AllocationList items={items} labelOf={(a) => (a.id != null ? app.label(a.id) : t('dash.untagged'))} />
        </>
      )}
    </section>
  )
}

export function PositionsValueCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const nav = useNavigate()
  return (
    <section className="card wide">
      <div className="card-head"><h2>{t('dash.positionsTitle')}</h2><span className="small muted">{t('dash.current')}</span></div>
      <PositionBars lines={d.positions} onOpen={(id) => nav(`/positions/${id}`)} />
      <p className="small muted" style={{ margin: '14px 0 0' }}>{t('dash.barsHint')}</p>
    </section>
  )
}

export function PositionsGainCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  return (
    <section className="card wide">
      <div className="card-head"><h2>{t('dash.gainTitle')}</h2><span className="small muted">{t('dash.current')}</span></div>
      <GainBars lines={d.positions} />
    </section>
  )
}

export const WIDGETS: Record<string, (p: { d: GlobalDashboard }) => React.ReactElement> = {
  keyFigures: KeyFigures,
  valueChart: ValueCard,
  gainsTable: GainsStrip,
  gainByClass: GainByClassCard,
  allocationClass: ({ d }) => <AllocationCard d={d} by="class" />,
  allocationAccount: ({ d }) => <AllocationCard d={d} by="account" />,
  allocationCategory: CategoryAllocationCard,
  positionsValue: PositionsValueCard,
  positionsGain: PositionsGainCard,
}

