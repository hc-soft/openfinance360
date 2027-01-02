import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useGet } from '../api/hooks'
import type { GlobalDashboard, Position, WealthView } from '../api/types'
import { PeriodBar } from '../components/Layout'
import { DashboardPicker, useDashboardChoice } from '../components/DashboardPicker'
import { DueTemplates } from '../components/OperationTools'
import { DEFAULT_BLOCKS, HidingPicker, HidingProvider, useDashboardBlocks, useDashboardHiding } from '../components/DashboardHiding'
import { ErrorBox, Loading, MultiSelect } from '../components/Ui'
import { useCategories } from '../components/Forms'
import { AllocationCard, CategoryAllocationCard, GainByClassCard, GainsStrip, KeyFigures, Notices, PositionsGainCard, PositionsValueCard, RealEstateCard, shownView, ValueCard, VIEW_WIDGETS, WEALTH_VIEWS, WIDGETS, WealthViewPicker } from '../components/Widgets'
import { scopeQuery, useApp } from '../lib/app'

export function SelectionFilter({ accounts, positions, onChange }: { accounts: number[]; positions: number[]; onChange: (a: number[], p: number[]) => void }) {
  const { t } = useTranslation()
  const all = useGet<Position[]>('/positions')
  const ps = all.data ?? []
  const accountOpts = [...new Map(ps.map((p) => [p.accountId, p.accountName])).entries()].map(([id, label]) => ({ id: -id, label, group: t('filter.accounts') }))
  const posOpts = ps.map((p) => ({ id: p.positionId, label: `${p.accountName} › ${p.assetCode}`, group: t('filter.positions') }))
  const value = [...accounts.map((a) => -a), ...positions]
  const n = accounts.length + positions.length
  return (
    <MultiSelect label={n === 0 ? t('filter.allAccounts') : t('filter.nAccounts', { count: n })} options={[...accountOpts, ...posOpts]} value={value}
      onChange={(v) => onChange(v.filter((x) => x < 0).map((x) => -x), v.filter((x) => x > 0))} />
  )
}

/** Filter on category values (purpose, risk level…): within a category any chosen value matches; across categories all must. */
export function CategoryFilter({ value, onChange }: { value: number[]; onChange: (v: number[]) => void }) {
  const { t } = useTranslation()
  const app = useApp()
  const cats = useCategories()
  if (cats.length === 0) return null
  const options = cats.flatMap(({ dimension, values }) => values.map((v) => ({ id: v.listValueId, label: app.label(v), group: app.label(dimension) })))
  return (
    <MultiSelect label={value.length === 0 ? t('filter.allCategories') : t('filter.nCategories', { count: value.length })} options={options} value={value} onChange={onChange} />
  )
}

export default function Dashboard() {
  const app = useApp()
  const { t } = useTranslation()
  const [accounts, setAccounts] = useState<number[]>([])
  const [positions, setPositions] = useState<number[]>([])
  const [tags, setTags] = useState<number[]>([])
  const [view, setViewState] = useState<WealthView>(() => {
    const saved = localStorage.getItem('of360.dashView') as WealthView | null
    return saved && WEALTH_VIEWS.includes(saved) ? saved : 'NET'
  })
  const setView = (v: WealthView) => { setViewState(v); localStorage.setItem('of360.dashView', v) }
  const q = useGet<GlobalDashboard>(`/dashboard/global?${scopeQuery(app, { accounts, positions, tags })}`, { refetchInterval: 60_000 })
  const d = q.data
  const choice = useDashboardChoice()
  const custom = choice.current
  const hiding = useDashboardHiding(app.workspaceId, custom?.customDashboardId ?? null)
  const blocks = useDashboardBlocks(d, d ? shownView(d, view) : view, custom ? custom.layout.map((w) => w.type).filter((x) => x in WIDGETS) : DEFAULT_BLOCKS)
  const on = (...ids: string[]) => ids.some((id) => !hiding.hidden.has(id))
  const now = new Intl.DateTimeFormat(app.lang, { dateStyle: 'full' }).format(new Date())
  return (
    <>
      <header className="page-head">
        <div>
          <p className="crumb">{app.endDate ? t('dash.situationAt', { date: app.fmt.date(app.endDate) }) : now.replace(/^./, (c) => c.toUpperCase())}</p>
          <h1>{t('dash.title')}</h1>
          <DashboardPicker dashboards={choice.dashboards} current={custom} onSelect={choice.select}>
            <HidingPicker blocks={blocks} hiding={hiding} />
          </DashboardPicker>
        </div>
        <PeriodBar withEndDate>
          <SelectionFilter accounts={accounts} positions={positions} onChange={(a, p) => { setAccounts(a); setPositions(p) }} />
          <CategoryFilter value={tags} onChange={setTags} />
        </PeriodBar>
      </header>
      <DueTemplates />
      <ErrorBox error={q.error ?? choice.error} />
      <HidingProvider value={hiding}>
      {!d || choice.pending ? <Loading /> : d.positions.length === 0 && d.series.length === 0 ? (
        <div className="card empty">{t('dash.empty')}</div>
      ) : custom ? (
        <>
          <Notices d={d} />
          {custom.layout.some((w) => VIEW_WIDGETS.includes(w.type)) && <WealthViewPicker d={d} view={view} onChange={setView} />}
          {custom.layout.length === 0 && <div className="card empty">{t('custom.empty')}</div>}
          {custom.layout.map((w, i) => {
            const W = WIDGETS[w.type]
            return W && on(w.type) && <W key={i} d={d} view={view} />
          })}
        </>
      ) : (
        <>
          <Notices d={d} />
          <WealthViewPicker d={d} view={view} onChange={setView} />
          {on('keyFigures') && <KeyFigures d={d} view={view} />}
          {on('valueChart') && <ValueCard d={d} view={view} />}
          {on('gainByClass') && <GainByClassCard d={d} />}
          {on('gainsTable') && <GainsStrip d={d} />}
          {on('allocationClass', 'positionsValue') && (
            <div className="grid-2">
              {on('allocationClass') && <AllocationCard d={d} by="class" view={view} />}
              {on('positionsValue') && <PositionsValueCard d={d} />}
            </div>
          )}
          {view !== 'FINANCIAL' && on('realEstate') && <RealEstateCard d={d} />}
          {on('allocationAccount', 'allocationCategory') && (
            <div className="grid-2">
              {on('allocationAccount') && <AllocationCard d={d} by="account" />}
              {on('allocationCategory') && <CategoryAllocationCard d={d} />}
            </div>
          )}
          {on('positionsGain') && <PositionsGainCard d={d} />}
        </>
      )}
      {d && blocks.length > 0 && !blocks.some((b) => on(b.id)) && <div className="card empty">{t('hiding.allHidden')}</div>}
      </HidingProvider>
    </>
  )
}
