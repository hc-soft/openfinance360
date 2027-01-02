import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { PERIODS, type Dec, type GlobalDashboard, type WealthView } from '../api/types'
import { useApp } from '../lib/app'
import { num, tone } from '../lib/format'
import { usePeriodLabel } from './Layout'
import { AllocationDonut, AllocationList, ExpandChart, GainBars, NetWorthChart, NetWorthLegend, PositionBars, StackedChart, useTrendMode, ValueChart, ValueLegend } from './Charts'
import { ChartZoom } from './ChartZoom'
import { Button } from './Button'
import { HiddenRows, HideButton, rowKey, useHiding } from './DashboardHiding'

export const WEALTH_VIEWS: WealthView[] = ['NET', 'GROSS', 'FINANCIAL']

/** The view the dashboard can show: real estate and loans only count when the workspace has some and no filter applies. */
export function shownView(d: GlobalDashboard, view: WealthView = 'FINANCIAL'): WealthView {
  return d.netWorth?.available && d.netWorth.included ? view : 'FINANCIAL'
}

/** Net worth / gross / financial selector, shown when the workspace has properties or loans. */
export function WealthViewPicker({ d, view, onChange }: { d: GlobalDashboard; view: WealthView; onChange: (v: WealthView) => void }) {
  const { t } = useTranslation()
  if (!d.netWorth?.available) return null
  const shown = shownView(d, view)
  return (
    <div className="view-pick">
      <div role="group" className="segmented" aria-label={t('dash.view')}>
        {WEALTH_VIEWS.map((v) => (
          <button key={v} type="button" aria-pressed={shown === v} disabled={!d.netWorth?.included && v !== 'FINANCIAL'} onClick={() => onChange(v)}>{t(`dash.views.${v}`)}</button>
        ))}
      </div>
      <span className="small muted">{d.netWorth.included ? t(`dash.viewHint.${shown}`) : t('dash.viewFiltered')}</span>
    </div>
  )
}

/** One key figure, that can be hidden. */
function Figure({ id, label, children }: { id: string; label: string; children: ReactNode }) {
  const key = rowKey('keyFigures', id)
  if (useHiding()?.hidden.has(key)) return null
  return <div><p className="k">{label}</p>{children}<HideButton row id={key} label={label} /></div>
}

export function KeyFigures({ d, view }: { d: GlobalDashboard; view?: WealthView }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const period = usePeriodLabel(true)
  const s = d.summary
  const v = shownView(d, view)
  const nw = d.netWorth
  const figures = ['value', ...(v !== 'FINANCIAL' && nw ? ['financial'] : []), 'netDeposits', 'periodGain', 'twr', 'totalGain', ...(num(s.estimatedInterest) > 0 ? ['interest'] : [])]
  return (
    <section aria-label={t('dash.totalValue')} className="figures">
      {v === 'FINANCIAL' || !nw ? (
        <Figure id="value" label={t('dash.totalValue')}><p className="v big num">{fmt.money(s.value, s.currency)}</p></Figure>
      ) : (
        <>
          <Figure id="value" label={t(`dash.views.${v}`)}>
            <p className="v big num">{fmt.money(v === 'NET' ? nw.net : nw.gross, s.currency)}</p>
            <p className="s muted num">
              {t('dash.realEstateShort', { amount: fmt.money(nw.realEstate, s.currency) })}
              {v === 'NET' && num(nw.debt) > 0 ? ` · ${t('dash.debtShort', { amount: fmt.money(nw.debt, s.currency) })}` : ''}
            </p>
          </Figure>
          <Figure id="financial" label={t('dash.financialWealth')}><p className="v num">{fmt.money(nw.financial, s.currency)}</p></Figure>
        </>
      )}
      <Figure id="netDeposits" label={t('dash.netDeposits')}><p className="v num">{fmt.money(s.netDeposits, s.currency)}</p></Figure>
      <Figure id="periodGain" label={t('dash.gainPeriod', { period })}>
        <p className={`v num ${tone(s.periodGain.gain)}`}>{fmt.signedMoney(s.periodGain.gain, s.currency)}</p>
        <p className={`s num ${tone(s.periodGain.pct)}`} title={t('dash.periodGainPctHint')}>{fmt.pct(s.periodGain.pct)}</p>
      </Figure>
      <Figure id="twr" label={t('dash.twr', { period })}>
        <p className={`v num ${tone(s.periodGain.twr)}`}>{fmt.pct(s.periodGain.twr)}</p>
        <p className="s muted">{t('dash.twrHint')}</p>
      </Figure>
      <Figure id="totalGain" label={t('dash.totalGain')}>
        <p className={`v num ${tone(s.totalGain)}`}>{fmt.signedMoney(s.totalGain, s.currency)}</p>
        <p className={`s num ${tone(s.totalGainPct)}`} title={t('dash.totalGainPctHint')}>{fmt.pct(s.totalGainPct)}</p>
      </Figure>
      {num(s.estimatedInterest) > 0 && (
        <Figure id="interest" label={t('dash.interest')}>
          <p className="v num">{fmt.money(s.estimatedInterest, s.currency)}</p>
          <p className="s muted num">{t('dash.interestNet', { amount: fmt.money(s.estimatedInterestNet, s.currency) })}</p>
        </Figure>
      )}
      <HiddenRows keys={figures.map((id) => rowKey('keyFigures', id))} />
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

export function ValueCard({ d, view }: { d: GlobalDashboard; view?: WealthView }) {
  const { t } = useTranslation()
  const trend = useTrendMode()
  const v = shownView(d, view)
  if (v !== 'FINANCIAL' && d.netWorth) {
    const pts = d.netWorth.series
    return (
      <ChartZoom>
        <section className="card">
          <div className="card-head">
            <h2>{t('dash.evolution')}</h2>
            <div className="card-tools">
              <NetWorthLegend view={v} trend={trend} />
              <ExpandChart title={t('dash.evolution')} zeroToggle trend={trend}>
                {(h) => <><div style={{ marginBottom: 12 }}><NetWorthLegend view={v} trend={trend} /></div><NetWorthChart points={pts} view={v} trend={trend} height={h} /></>}
              </ExpandChart>
              <HideButton id="valueChart" label={t('dash.evolution')} />
            </div>
          </div>
          <NetWorthChart points={pts} view={v} trend={trend} />
        </section>
      </ChartZoom>
    )
  }
  return (
    <ChartZoom>
      <section className="card">
        <div className="card-head">
          <h2>{t('dash.evolution')}</h2>
          <div className="card-tools">
            <ValueLegend trend={trend} />
            <ExpandChart title={t('dash.evolution')} zeroToggle trend={trend}>
              {(h) => <><div style={{ marginBottom: 12 }}><ValueLegend trend={trend} /></div><ValueChart points={d.series} trend={trend} height={h} /></>}
            </ExpandChart>
            <HideButton id="valueChart" label={t('dash.evolution')} />
          </div>
        </div>
        <ValueChart points={d.series} trend={trend} />
      </section>
    </ChartZoom>
  )
}

export function GainsStrip({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const hiding = useHiding()
  return (
    <section aria-label={t('dash.gainsByPeriod')} className="card flush">
      <div className="gains-strip">
        {PERIODS.map((p) => {
          const key = rowKey('gainsTable', p)
          if (hiding?.hidden.has(key)) return null
          const g = d.summary.gainsByPeriod[p]
          const label = t(`period.long.${p}`).replace(/^./, (c) => c.toUpperCase())
          return (
            <div key={p}>
              <p className="k">{label}</p>
              <p className={`v num ${tone(g?.gain)}`}>{fmt.signedMoney(g?.gain)}</p>
              <p className={`small num ${tone(g?.pct)}`} title={t('dash.periodGainPctHint')}>{fmt.pct(g?.pct)}</p>
              <HideButton row id={key} label={label} />
            </div>
          )
        })}
      </div>
      <HiddenRows keys={PERIODS.map((p) => rowKey('gainsTable', p))} />
    </section>
  )
}

export function GainByClassCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const app = useApp()
  const period = usePeriodLabel(true)
  const labelOf = (k: string) => app.label(app.byCode('ASSET_CLASS', k)) || k
  return (
    <ChartZoom>
      <section className="card">
        <div className="card-head">
          <h2>{t('dash.gainByClass')}</h2>
          <div className="card-tools">
            <span className="small muted">{period}</span>
            <ExpandChart title={`${t('dash.gainByClass')} · ${period}`}>{(h) => <StackedChart series={d.gainByClass} labelOf={labelOf} height={h} />}</ExpandChart>
            <HideButton id="gainByClass" label={t('dash.gainByClass')} />
          </div>
        </div>
        <StackedChart series={d.gainByClass} labelOf={labelOf} />
      </section>
    </ChartZoom>
  )
}

export function AllocationCard({ d, by, view }: { d: GlobalDashboard; by: 'class' | 'account'; view?: WealthView }) {
  const { t } = useTranslation()
  const app = useApp()
  const v = shownView(d, view)
  const withRealEstate = by === 'class' && v !== 'FINANCIAL' && !!d.netWorth
  const items = by === 'class' ? (withRealEstate ? d.netWorth!.allocationByClass : d.allocationByClass) : d.allocationByAccount
  const block = by === 'class' ? 'allocationClass' : 'allocationAccount'
  const title = by === 'class' ? t('dash.byClass') : t('dash.byAccount')
  const debt = d.netWorth ? num(d.netWorth.debt) : 0
  return (
    <section className="card">
      <div className="card-head"><h2>{title}</h2><HideButton id={block} label={title} /></div>
      {by === 'class'
        ? <AllocationDonut block={block} items={items} labelOf={(a) => (a.key === 'PROPERTIES' ? t('dash.properties') : app.label(a.id) || a.key)} />
        : <AllocationList block={block} items={items} labelOf={(a) => a.key} />}
      <HiddenRows keys={items.map((a) => rowKey(block, a.key))} />
      {withRealEstate && v === 'NET' && debt > 0 && (
        <p className="small muted num" style={{ margin: '14px 0 0' }}>
          {t('dash.allocationNet', { debt: app.fmt.money(d.netWorth!.debt), net: app.fmt.money(d.netWorth!.net) })}
        </p>
      )}
    </section>
  )
}

/** Properties (share held) and loans (capital still due, share borne) counted in the net worth. */
export function RealEstateCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const nav = useNavigate()
  const hiding = useHiding()
  const nw = d.netWorth
  if (!nw?.included || (nw.properties.length === 0 && nw.loans.length === 0)) return null
  const row = (key: string, label: string, kind: string, value: Dec, negative = false) => !hiding?.hidden.has(rowKey('realEstate', key)) && (
    <div key={key} className="alloc-row">
      <span className="grow">{label} <span className="small muted">· {kind}</span></span>
      <span className={`num${negative ? ' loss' : ''}`} style={{ fontWeight: 500 }}>{negative ? fmt.money(-num(value)) : fmt.money(value)}</span>
      <HideButton row id={rowKey('realEstate', key)} label={label} />
    </div>
  )
  return (
    <section className="card">
      <div className="card-head">
        <h2>{t('dash.realEstateAndLoans')}</h2>
        <div className="card-tools">
          <Button icon="arrowRight" ghost small type="button" onClick={() => nav('/real-estate')}>{t('dash.manage')}</Button>
          <HideButton id="realEstate" label={t('dash.realEstateAndLoans')} />
        </div>
      </div>
      {nw.properties.map((p) => row(`p${p.id}`, p.name, t(`realEstate.usages.${p.kind}`, { defaultValue: p.kind }), p.value))}
      {nw.loans.map((l) => row(`l${l.id}`, l.name, t(`loans.kinds.${l.kind}`, { defaultValue: l.kind }), l.value, true))}
      <div className="alloc-row" style={{ borderTop: '1px solid var(--line-soft)', marginTop: 6, paddingTop: 8 }}>
        <span className="grow" style={{ fontWeight: 600 }}>{t('dash.realEstateNet')}</span>
        <span className="num" style={{ fontWeight: 600 }}>{fmt.money(num(nw.realEstate) - num(nw.debt))}</span>
      </div>
      <HiddenRows keys={[...nw.properties.map((p) => rowKey('realEstate', `p${p.id}`)), ...nw.loans.map((l) => rowKey('realEstate', `l${l.id}`))]} />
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
  const block = rowKey('allocationCategory', current?.listValueId ?? '')
  const allUntagged = items.every((a) => a.id == null)
  return (
    <section className="card">
      <div className="card-head">
        <h2>{t('dash.byCategory')}</h2>
        <div className="card-tools">
          {available.length > 1 && (
            <div role="group" className="segmented" aria-label={t('filter.categories')}>
              {available.map((x) => (
                <button key={x.listValueId} type="button" aria-pressed={x === current} onClick={() => setPicked(String(x.listValueId))}>{app.label(x)}</button>
              ))}
            </div>
          )}
          <HideButton id="allocationCategory" label={t('dash.byCategory')} />
        </div>
      </div>
      {!current || allUntagged ? <p className="muted small">{t('dash.noCategories')}</p> : (
        <>
          {available.length === 1 && <p className="small muted" style={{ margin: '0 0 12px' }}>{app.label(current)}</p>}
          <AllocationList block={block} items={items} labelOf={(a) => (a.id != null ? app.label(a.id) : t('dash.untagged'))} />
          <HiddenRows keys={items.map((a) => rowKey(block, a.key))} />
        </>
      )}
    </section>
  )
}

/** What the per-position cards show: today's situation, or the one at the end date. */
function useSituationLabel() {
  const app = useApp()
  const { t } = useTranslation()
  return app.endDate ? t('dash.situationAt', { date: app.fmt.date(app.endDate) }) : t('dash.current')
}

export function PositionsValueCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const nav = useNavigate()
  const situation = useSituationLabel()
  return (
    <section className="card wide">
      <div className="card-head"><h2>{t('dash.positionsTitle')}</h2><div className="card-tools"><span className="small muted">{situation}</span><HideButton id="positionsValue" label={t('dash.positionsTitle')} /></div></div>
      <PositionBars block="positionsValue" lines={d.positions} onOpen={(id) => nav(`/positions/${id}`)} />
      <HiddenRows keys={d.positions.map((p) => rowKey('positionsValue', p.positionId))} />
      <p className="small muted" style={{ margin: '14px 0 0' }}>{t('dash.barsHint')}</p>
    </section>
  )
}

export function PositionsGainCard({ d }: { d: GlobalDashboard }) {
  const { t } = useTranslation()
  const situation = useSituationLabel()
  return (
    <section className="card wide">
      <div className="card-head"><h2>{t('dash.gainTitle')}</h2><div className="card-tools"><span className="small muted">{situation}</span><HideButton id="positionsGain" label={t('dash.gainTitle')} /></div></div>
      <GainBars block="positionsGain" lines={d.positions} />
      <HiddenRows keys={d.positions.map((p) => rowKey('positionsGain', p.positionId))} />
    </section>
  )
}

/** Widgets whose figures follow the net worth / gross / financial selector. */
export const VIEW_WIDGETS = ['keyFigures', 'valueChart', 'allocationClass']

export const WIDGETS: Record<string, (p: { d: GlobalDashboard; view?: WealthView }) => React.ReactElement> = {
  keyFigures: KeyFigures,
  valueChart: ValueCard,
  gainsTable: GainsStrip,
  gainByClass: GainByClassCard,
  allocationClass: ({ d, view }) => <AllocationCard d={d} by="class" view={view} />,
  allocationAccount: ({ d }) => <AllocationCard d={d} by="account" />,
  allocationCategory: CategoryAllocationCard,
  positionsValue: PositionsValueCard,
  positionsGain: PositionsGainCard,
}

