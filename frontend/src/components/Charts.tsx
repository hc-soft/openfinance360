import { useEffect, useRef, useState, useSyncExternalStore, type ReactNode } from 'react'
import { Area, AreaChart, CartesianGrid, Cell, Line, LineChart, Pie, PieChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { useTranslation } from 'react-i18next'
import type { Allocation, GroupSeries, NetWorthPoint, PositionLine, SeriesPoint, TrendMode, WealthView } from '../api/types'
import { HideButton, rowKey, useHiding } from './DashboardHiding'
import { useApp } from '../lib/app'
import { num, tone } from '../lib/format'
import { trendLine } from '../lib/trend'
import { RIGHT_MARGIN, Y_AXIS_WIDTH, ZoomArea, useChartZoom } from './ChartZoom'
import { Icon } from './Icons'
import { Modal } from './Ui'

export const PALETTE = ['var(--accent)', '#5AA9F0', '#0B2545', '#8A8F96', '#C28A3A', '#D6D3C9', '#3E7C6B', '#9C6B9E', '#6C8EBF', '#B5A16A']
const darkSafe = (c: string) => (c === '#0B2545' && document.documentElement.dataset.theme === 'dark' ? '#DCEBFB' : c)
export const colorAt = (i: number) => darkSafe(PALETTE[i % PALETTE.length])

function useAxis() {
  const { fmt, lang } = useApp()
  const date = (iso: string) => new Intl.DateTimeFormat(lang, { month: 'short', year: '2-digit' }).format(new Date(iso + 'T00:00:00'))
  const day = (iso: string) => new Intl.DateTimeFormat(lang, { day: 'numeric', month: 'short' }).format(new Date(iso + 'T00:00:00'))
  /** X axis props: one tick per month (or per few days on short ranges), never two identical labels, fewer when the chart is narrow. */
  const xAxis = (dates: string[]) => {
    if (dates.length < 2) return { tickFormatter: date }
    const spanDays = (Date.parse(dates[dates.length - 1]) - Date.parse(dates[0])) / 86_400_000
    if (spanDays <= 92) return { tickFormatter: day, minTickGap: 40 }
    const firsts: string[] = []
    dates.forEach((d) => { if (!firsts.length || d.slice(0, 7) !== firsts[firsts.length - 1].slice(0, 7)) firsts.push(d) })
    // The first point may fall just before a month start (e.g. 31 May then 1 June): its label would overlap the next one.
    if (firsts.length > 1 && (Date.parse(firsts[1]) - Date.parse(firsts[0])) / 86_400_000 < 15) firsts.shift()
    const step = Math.ceil(firsts.length / 8)
    return { tickFormatter: date, ticks: firsts.filter((_, i) => i % step === 0), interval: 'equidistantPreserveStart' as const, minTickGap: 12 }
  }
  return { fmt, date, xAxis }
}

/** A chart option remembered in the browser and shared by every value chart (a change shows at once everywhere). */
function chartOption(key: string) {
  const listeners = new Set<() => void>()
  const read = () => localStorage.getItem(key) === '1'
  const set = (on: boolean) => {
    localStorage.setItem(key, on ? '1' : '0')
    listeners.forEach((l) => l())
  }
  const use = () => useSyncExternalStore((l) => { listeners.add(l); return () => { listeners.delete(l) } }, read)
  return { set, use }
}

/** Y axis starting at zero (instead of fitting the data). */
const yZero = chartOption('of360.yFromZero')
export const setYFromZero = yZero.set
export const useYFromZero = yZero.use

/** Trend line (see lib/trend) drawn over the value or the price. */
const trendShown = chartOption('of360.trend')
export const setShowTrend = trendShown.set
export const useShowTrend = trendShown.use
/** Trend of a chart: the one set on its account or asset, else the workspace's. */
export function useTrendMode(own?: TrendMode | null): TrendMode {
  const { workspace } = useApp()
  return own ?? workspace?.trendMode ?? 'LONG'
}
/** The trend to draw now: the chart's, or OFF when the button hides it. */
const useShownTrend = (mode: TrendMode): TrendMode => (useShowTrend() ? mode : 'OFF')
const TREND_COLOR = '#C28A3A'
/** Y axis domain: from zero when asked (Recharts still extends it below zero for negative values), else fitted to the data. */
const yDomain = (fromZero: boolean): [number | 'auto', 'auto'] => [fromZero ? 0 : 'auto', 'auto']

/** Toggle button: start the Y axis at zero or fit it to the data. */
export function YZeroToggle() {
  const { t } = useTranslation()
  const on = useYFromZero()
  return (
    <button type="button" className="icon-btn sm" onClick={() => setYFromZero(!on)} aria-pressed={on} aria-label={t('app.yAxisFromZero')} title={t('app.yAxisFromZero')}>
      <Icon.axisZero />
    </button>
  )
}

/** Toggle button: draw the trend line over the curve; its tooltip tells how it is smoothed. */
export function TrendToggle({ mode }: { mode: TrendMode }) {
  const { t } = useTranslation()
  const on = useShowTrend()
  return (
    <button type="button" className="icon-btn sm" onClick={() => setShowTrend(!on)} aria-pressed={on} aria-label={t('app.showTrend')} title={t(`trend.hints.${mode}`)}>
      <Icon.trend />
    </button>
  )
}

/** Legend entry of the trend line, shown only when it is drawn. */
function TrendLegendItem({ mode }: { mode: TrendMode }) {
  const { t } = useTranslation()
  return useShownTrend(mode) !== 'OFF' ? <span><span style={{ width: 14, height: 3, background: TREND_COLOR, display: 'inline-block' }} />{t('app.trend')}</span> : null
}

/**
 * Small button for a card header that opens the chart in a large dialog, to read the curve better.
 * The dialog can also switch to the browser's full screen. `children` draws the chart at the given height.
 * `trend` adds the button of the trend line, unless the trend is off for this chart.
 */
export function ExpandChart({ title, children, zeroToggle = false, trend = 'OFF' }: { title: string; children: (height: number) => ReactNode; zeroToggle?: boolean; trend?: TrendMode }) {
  const { t } = useTranslation()
  const trendToggle = trend !== 'OFF'
  const [open, setOpen] = useState(false)
  const [full, setFull] = useState(false)
  const [height, setHeight] = useState(480)
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    if (!open) return
    // Room left for the chart once the dialog header, padding and legend are taken.
    const measure = () => setHeight(Math.max(260, window.innerHeight - (document.fullscreenElement ? 130 : 180)))
    const onFullscreen = () => { setFull(!!ref.current && document.fullscreenElement === ref.current); measure() }
    measure()
    window.addEventListener('resize', measure)
    document.addEventListener('fullscreenchange', onFullscreen)
    return () => { window.removeEventListener('resize', measure); document.removeEventListener('fullscreenchange', onFullscreen) }
  }, [open])
  const close = () => {
    if (document.fullscreenElement) document.exitFullscreen().catch(() => undefined)
    setFull(false)
    setOpen(false)
  }
  const toggleFull = () => {
    if (full) document.exitFullscreen().catch(() => undefined)
    else ref.current?.requestFullscreen?.().catch(() => undefined)
  }
  return (
    <>
      {trendToggle && <TrendToggle mode={trend} />}
      {zeroToggle && <YZeroToggle />}
      <button type="button" className="icon-btn sm" onClick={() => setOpen(true)} aria-label={t('app.expandChart')} title={t('app.expandChart')}><Icon.expand /></button>
      <Modal title={title} open={open} onClose={close} className="chart-full" dialogRef={ref} actions={zeroToggle || trendToggle || document.fullscreenEnabled ? (<>
        {trendToggle && <TrendToggle mode={trend} />}
        {zeroToggle && <YZeroToggle />}
        {document.fullscreenEnabled && (
          <button type="button" className="icon-btn" onClick={toggleFull} aria-pressed={full}
            aria-label={full ? t('app.exitFullscreen') : t('app.fullscreen')} title={full ? t('app.exitFullscreen') : t('app.fullscreen')}>
            {full ? <Icon.fullscreenExit /> : <Icon.fullscreen />}
          </button>)}
      </>) : null}>
        {open && children(height)}
      </Modal>
    </>
  )
}

/** Legend of the value chart: value (line) and net deposits (dashed). */
export function ValueLegend({ trend, balanceOnly = false }: { trend: TrendMode; balanceOnly?: boolean }) {
  const { t } = useTranslation()
  return (
    <div className="legend">
      <span><span style={{ width: 14, height: 2, background: 'var(--accent)', display: 'inline-block' }} />{balanceOnly ? t('accounts.balance') : t('dash.value')}</span>
      {!balanceOnly && <span><span style={{ width: 14, borderTop: '2px dashed var(--faint)', display: 'inline-block' }} />{t('dash.netDeposits')}</span>}
      <TrendLegendItem mode={trend} />
    </div>
  )
}

/** Default height of the dashboard charts (in a card; the enlarged dialog passes its own). */
export const CHART_HEIGHT = 325

/** Value (line + light fill) and net deposits (dashed) over the period; [balanceOnly] (current accounts) draws the balance alone. */
export function ValueChart({ points, trend, height = CHART_HEIGHT, balanceOnly = false }: { points: SeriesPoint[]; trend: TrendMode; height?: number; balanceOnly?: boolean }) {
  const { t } = useTranslation()
  const { fmt, xAxis } = useAxis()
  const fromZero = useYFromZero()
  const shownTrend = useShownTrend(trend)
  const showTrend = shownTrend !== 'OFF'
  const zoom = useChartZoom(points.map((p) => ({ d: p.date, v: num(p.value), n: num(p.netDeposits), g: num(p.cumulativeGain) })))
  const data = withTrend(zoom.rows, (r) => r.v, shownTrend)
  const first = data[0], last = data[data.length - 1]
  return (
    <div role="img" aria-label={first && last ? `${t('dash.value')}: ${fmt.money(first.v)} → ${fmt.money(last.v)}; ${t('dash.netDeposits')}: ${fmt.money(first.n)} → ${fmt.money(last.n)}` : t('dash.value')}>
      <ZoomArea zoom={zoom}>
        <ResponsiveContainer width="100%" height={height}>
          <AreaChart data={data} margin={{ top: 8, right: RIGHT_MARGIN, left: 0, bottom: 0 }}>
            <CartesianGrid vertical={false} stroke="var(--line-soft)" />
            <XAxis dataKey="d" tickLine={false} axisLine={false} minTickGap={40} {...xAxis(data.map((r) => String(r.d)))} />
            <YAxis tickFormatter={(v) => fmt.compact(v)} tickLine={false} axisLine={false} width={Y_AXIS_WIDTH} domain={yDomain(fromZero)} />
            <Tooltip content={({ active, payload }) => active && payload?.length ? (
              <div className="chart-tip num">
                <p>{fmt.date(String(payload[0].payload.d))}</p>
                <p>{balanceOnly ? t('accounts.balance') : t('dash.value')}: {fmt.money(payload[0].payload.v)}</p>
                {showTrend && payload[0].payload.m != null && <p style={{ color: TREND_COLOR }}>{t('app.trend')}: {fmt.money(payload[0].payload.m)}</p>}
                {!balanceOnly && <p className="muted">{t('dash.netDeposits')}: {fmt.money(payload[0].payload.n)}</p>}
                {!balanceOnly && <p className={tone(payload[0].payload.g)}>{t('dash.cumulativeGain')}: {fmt.signedMoney(payload[0].payload.g)}</p>}
              </div>) : null} />
            <Area type="monotone" dataKey="v" stroke="var(--accent)" strokeWidth={2} fill="var(--accent)" fillOpacity={0.07} isAnimationActive={false} />
            {!balanceOnly && <Area type="stepAfter" dataKey="n" stroke="var(--faint)" strokeWidth={1.5} strokeDasharray="5 4" fill="none" isAnimationActive={false} />}
            {showTrend && <TrendLine />}
          </AreaChart>
        </ResponsiveContainer>
      </ZoomArea>
    </div>
  )
}

/** Legend of the net worth chart: the total shown (net or gross) and its financial part. */
export function NetWorthLegend({ view, trend }: { view: WealthView; trend: TrendMode }) {
  const { t } = useTranslation()
  return (
    <div className="legend">
      <span><span style={{ width: 14, height: 2, background: 'var(--accent)', display: 'inline-block' }} />{t(`dash.views.${view}`)}</span>
      <span><span style={{ width: 14, borderTop: '2px dashed var(--faint)', display: 'inline-block' }} />{t('dash.financialPart')}</span>
      <TrendLegendItem mode={trend} />
    </div>
  )
}

/** Net worth (or gross wealth) over the period, with the financial part dashed; the tooltip breaks it down. */
export function NetWorthChart({ points, view, trend, height = CHART_HEIGHT }: { points: NetWorthPoint[]; view: WealthView; trend: TrendMode; height?: number }) {
  const { t } = useTranslation()
  const { fmt, xAxis } = useAxis()
  const fromZero = useYFromZero()
  const shownTrend = useShownTrend(trend)
  const showTrend = shownTrend !== 'OFF'
  const zoom = useChartZoom(points.map((p) => {
    const f = num(p.financial), r = num(p.realEstate), debt = num(p.debt)
    return { d: p.date, f, r, debt, v: f + r - (view === 'NET' ? debt : 0) }
  }))
  const data = withTrend(zoom.rows, (r) => r.v, shownTrend)
  const first = data[0], last = data[data.length - 1]
  const label = t(`dash.views.${view}`)
  return (
    <div role="img" aria-label={first && last ? `${label}: ${fmt.money(first.v)} → ${fmt.money(last.v)}` : label}>
      <ZoomArea zoom={zoom}>
        <ResponsiveContainer width="100%" height={height}>
          <AreaChart data={data} margin={{ top: 8, right: RIGHT_MARGIN, left: 0, bottom: 0 }}>
            <CartesianGrid vertical={false} stroke="var(--line-soft)" />
            <XAxis dataKey="d" tickLine={false} axisLine={false} minTickGap={40} {...xAxis(data.map((r) => String(r.d)))} />
            <YAxis tickFormatter={(v) => fmt.compact(v)} tickLine={false} axisLine={false} width={Y_AXIS_WIDTH} domain={yDomain(fromZero)} />
            <Tooltip content={({ active, payload }) => {
              if (!active || !payload?.length) return null
              const r = payload[0].payload as (typeof data)[number]
              return (
                <div className="chart-tip num">
                  <p>{fmt.date(String(r.d))}</p>
                  <p style={{ fontWeight: 600 }}>{label}: {fmt.money(r.v)}</p>
                  {showTrend && r.m != null && <p style={{ color: TREND_COLOR }}>{t('app.trend')}: {fmt.money(r.m)}</p>}
                  <p className="muted">{t('dash.financial')}: {fmt.money(r.f)}</p>
                  <p className="muted">{t('dash.realEstate')}: {fmt.money(r.r)}</p>
                  {view === 'NET' && <p className="muted">{t('dash.debt')}: {fmt.money(-r.debt)}</p>}
                </div>
              )
            }} />
            <Area type="monotone" dataKey="v" stroke="var(--accent)" strokeWidth={2} fill="var(--accent)" fillOpacity={0.07} isAnimationActive={false} />
            <Area type="monotone" dataKey="f" stroke="var(--faint)" strokeWidth={1.5} strokeDasharray="5 4" fill="none" isAnimationActive={false} />
            {showTrend && <TrendLine />}
          </AreaChart>
        </ResponsiveContainer>
      </ZoomArea>
    </div>
  )
}

/** The part of a value above zero (sign 1) or below it (-1); all of it with 0. */
export const signPart = (v: number, sign: number) => (sign === 0 || Math.sign(v) === sign ? v : 0)

/**
 * Stacked areas: one series per group (gain by class, value by family).
 * Positive and negative values are stacked apart (above and below zero), so a losing class does not hide a winning one:
 * a group is drawn as two areas, since a single one would jump from one stack to the other each time it crosses zero.
 * The tooltip gives each group and the total.
 */
export function StackedChart({ series, labelOf, height = CHART_HEIGHT, stacked = true }: { series: GroupSeries[]; labelOf: (k: string) => string; height?: number; stacked?: boolean }) {
  const { t } = useTranslation()
  const { fmt, xAxis } = useAxis()
  const byDate = new Map<string, { d: string; [key: string]: number | string }>()
  series.forEach((s) => s.points.forEach((p) => {
    const row = byDate.get(p.first) ?? { d: p.first }
    row[s.key] = num(p.second)
    byDate.set(p.first, row)
  }))
  const all = [...byDate.values()].sort((a, b) => a.d.localeCompare(b.d))
  // Series are downsampled independently: carry each one forward so stacks stay aligned.
  const last: Record<string, number> = {}
  all.forEach((row) => series.forEach((s) => {
    if (row[s.key] === undefined) row[s.key] = last[s.key] ?? 0
    else last[s.key] = row[s.key] as number
  }))
  const zoom = useChartZoom(all)
  const data = zoom.rows
  const signs = stacked && data.some((row) => series.some((s) => num(row[s.key] as number) < 0)) ? [1, -1] : [0]
  return (
    <>
      <div className="legend" style={{ marginBottom: 12 }}>
        {series.map((s, i) => <span key={s.key}><span className="swatch" style={{ background: colorAt(i) }} />{labelOf(s.key)}</span>)}
      </div>
      <ZoomArea zoom={zoom}>
        <ResponsiveContainer width="100%" height={height}>
          <AreaChart data={data} margin={{ top: 8, right: RIGHT_MARGIN, left: 0, bottom: 0 }}>
            <CartesianGrid vertical={false} stroke="var(--line-soft)" />
            <XAxis dataKey="d" tickLine={false} axisLine={false} minTickGap={40} {...xAxis(data.map((r) => String(r.d)))} />
            <YAxis tickFormatter={(v) => fmt.compact(v)} tickLine={false} axisLine={false} width={Y_AXIS_WIDTH} />
            <Tooltip content={({ active, payload }) => active && payload?.length ? (
              <div className="chart-tip num">
                <p>{fmt.date(String(payload[0].payload.d))}</p>
                {series.map((s) => <p key={s.key}>{labelOf(s.key)}: {fmt.money(payload[0].payload[s.key] as number)}</p>)}
                {stacked && series.length > 1 && <p style={{ fontWeight: 600 }}>{t('dash.total')}: {fmt.money(series.reduce((sum, s) => sum + num(payload[0].payload[s.key] as number), 0))}</p>}
              </div>) : null} />
            {signs.flatMap((sign) => series.map((s, i) => (
              <Area key={`${s.key}:${sign}`} type="monotone" dataKey={(row) => signPart(num(row[s.key]), sign)} stackId={stacked ? `stack${sign}` : undefined} stroke={colorAt(i)} fill={colorAt(i)} fillOpacity={stacked ? 0.35 : 0.06} strokeWidth={stacked ? 1 : 1.75} isAnimationActive={false} />
            )))}
          </AreaChart>
        </ResponsiveContainer>
      </ZoomArea>
    </>
  )
}

/** Price over the period; with the trend on, it is drawn over it (and a small legend says which is which). */
export function PriceChart({ points, trend, height = 220 }: { points: { d: string; p: number }[]; trend: TrendMode; height?: number }) {
  const { t } = useTranslation()
  const { fmt, xAxis } = useAxis()
  const fromZero = useYFromZero()
  const shownTrend = useShownTrend(trend)
  const showTrend = shownTrend !== 'OFF'
  const zoom = useChartZoom(points)
  const data = withTrend(zoom.rows, (r) => r.p, shownTrend)
  return (
    <>
      {showTrend && (
        <div className="legend" style={{ marginBottom: 8 }}>
          <span><span style={{ width: 14, height: 2, background: 'var(--accent)', display: 'inline-block' }} />{t('assets.price')}</span>
          <TrendLegendItem mode={trend} />
        </div>)}
      <ZoomArea zoom={zoom}>
        <ResponsiveContainer width="100%" height={height}>
          <LineChart data={data} margin={{ top: 8, right: RIGHT_MARGIN, left: 0, bottom: 0 }}>
            <CartesianGrid vertical={false} stroke="var(--line-soft)" />
            <XAxis dataKey="d" tickLine={false} axisLine={false} minTickGap={40} {...xAxis(data.map((r) => r.d))} />
            <YAxis tickLine={false} axisLine={false} width={Y_AXIS_WIDTH} domain={yDomain(fromZero)} tickFormatter={(v) => fmt.number(v, 2)} />
            <Tooltip content={({ active, payload }) => active && payload?.length ? (
              <div className="chart-tip num">
                <p>{fmt.date(String(payload[0].payload.d))}</p>
                <p>{t('assets.price')}: {fmt.price(payload[0].payload.p)}</p>
                {showTrend && payload[0].payload.m != null && <p style={{ color: TREND_COLOR }}>{t('app.trend')}: {fmt.number(payload[0].payload.m, 4)}</p>}
              </div>) : null} />
            <Line type="monotone" dataKey="p" stroke="var(--accent)" dot={false} strokeWidth={2} isAnimationActive={false} />
            {showTrend && <TrendLine />}
          </LineChart>
        </ResponsiveContainer>
      </ZoomArea>
    </>
  )
}

/** Adds the trend of a value as `m` to each row (null when it is off). */
function withTrend<R extends { d: string }>(rows: R[], valueOf: (r: R) => number, mode: TrendMode): (R & { m: number | null })[] {
  const line = trendLine(rows.map((r) => r.d), rows.map(valueOf), mode)
  return rows.map((r, i) => ({ ...r, m: line[i] }))
}

/** The trend curve: a thicker, warm-coloured line over the real one. */
function TrendLine() {
  return <Line type="monotone" dataKey="m" stroke={TREND_COLOR} strokeWidth={2.5} dot={false} activeDot={false} connectNulls isAnimationActive={false} />
}

/** Allocation: one segmented bar plus a list (no pie: easier to compare). */
export function AllocationList({ items, labelOf, block }: { items: Allocation[]; labelOf: (a: Allocation) => string; /** Dashboard block its rows are hidden from. */ block: string }) {
  const { fmt } = useApp()
  const hiding = useHiding()
  return (
    <>
      <div className="alloc-bar" aria-hidden="true">
        {items.map((a, i) => <span key={a.key} style={{ width: `${num(a.weight) * 100}%`, background: colorAt(i) }} />)}
      </div>
      {items.map((a, i) => !hiding?.hidden.has(rowKey(block, a.key)) && (
        <div key={a.key} className="alloc-row">
          <span className="swatch" style={{ background: colorAt(i) }} />
          <span className="grow">{labelOf(a)}</span>
          <span className="num muted" style={{ width: 64, textAlign: 'right' }}>{fmt.pct(a.weight, false)}</span>
          <span className="num" style={{ width: 104, textAlign: 'right', fontWeight: 500 }}>{fmt.money(a.value)}</span>
          <HideButton row id={rowKey(block, a.key)} label={labelOf(a)} />
        </div>
      ))}
    </>
  )
}

/** Allocation as a donut, total in the middle, with the same list beside it. */
export function AllocationDonut({ items, labelOf, block }: { items: Allocation[]; labelOf: (a: Allocation) => string; /** Dashboard block its rows are hidden from. */ block: string }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const hiding = useHiding()
  const data = items.filter((a) => num(a.value) > 0).map((a) => ({ key: a.key, value: num(a.value), color: colorAt(items.indexOf(a)), item: a }))
  const total = items.reduce((s, a) => s + num(a.value), 0)
  return (
    <div className="alloc-donut">
      <div className="donut" role="img" aria-label={items.map((a) => `${labelOf(a)} ${fmt.pct(a.weight, false)}`).join(', ')}>
        <ResponsiveContainer width="100%" height="100%">
          <PieChart>
            <Pie data={data} dataKey="value" nameKey="key" innerRadius="64%" outerRadius="100%" paddingAngle={data.length > 1 ? 1.5 : 0} startAngle={90} endAngle={-270} stroke="none" isAnimationActive={false}>
              {data.map((d) => <Cell key={d.key} fill={d.color} />)}
            </Pie>
            <Tooltip content={({ active, payload }) => active && payload?.length ? (
              <div className="chart-tip num">
                <p style={{ fontWeight: 600 }}>{labelOf(payload[0].payload.item)}</p>
                <p>{fmt.money(payload[0].payload.item.value)} · {fmt.pct(payload[0].payload.item.weight, false)}</p>
              </div>) : null} />
          </PieChart>
        </ResponsiveContainer>
        <div className="donut-center" aria-hidden="true">
          <span className="small muted">{t('dash.totalShort')}</span>
          <span className="num">{fmt.money(total)}</span>
        </div>
      </div>
      <div className="grow">
        {items.map((a, i) => !hiding?.hidden.has(rowKey(block, a.key)) && (
          <div key={a.key} className="alloc-row">
            <span className="swatch" style={{ background: colorAt(i) }} />
            <span className="grow">{labelOf(a)}</span>
            <span className="num muted" style={{ width: 56, textAlign: 'right' }}>{fmt.pct(a.weight, false)}</span>
            <span className="num" style={{ width: 96, textAlign: 'right', fontWeight: 500 }}>{fmt.money(a.value)}</span>
            <HideButton row id={rowKey(block, a.key)} label={labelOf(a)} />
          </div>
        ))}
      </div>
    </div>
  )
}

/** Horizontal bars: value (thick) and net deposits (thin) per position. */
export function PositionBars({ lines: all, onOpen, block }: { lines: PositionLine[]; onOpen?: (id: number) => void; /** Dashboard block its rows are hidden from. */ block: string }) {
  const { fmt } = useApp()
  const hiding = useHiding()
  const lines = all.filter((l) => !hiding?.hidden.has(rowKey(block, l.positionId)))
  const max = Math.max(1, ...lines.map((l) => Math.max(num(l.value), num(l.netDeposits))))
  return (
    <div className="pos-bars">
      {lines.map((l) => (
        <div key={l.positionId} className="pos-bar" onClick={() => onOpen?.(l.positionId)} style={{ cursor: onOpen ? 'pointer' : undefined }}>
          <div style={{ minWidth: 0 }}><p className="nm">{l.assetName}</p><p className="small muted">{l.accountName}</p></div>
          <div className="bars" aria-hidden="true">
            <span style={{ height: 8, background: 'var(--accent)', width: `${(Math.max(0, num(l.value)) / max) * 100}%` }} />
            <span style={{ height: 4, background: 'var(--bar-deposit)', width: `${(Math.max(0, num(l.netDeposits)) / max) * 100}%` }} />
          </div>
          <div className="num" style={{ textAlign: 'right' }}>
            <p style={{ fontWeight: 500 }}>{fmt.money(l.value)}</p>
            <p className={`small ${tone(l.totalGain)}`}>{fmt.signedMoney(l.totalGain)}</p>
          </div>
          <HideButton row id={rowKey(block, l.positionId)} label={`${l.accountName} › ${l.assetName}`} />
        </div>
      ))}
    </div>
  )
}

/** Horizontal bars centred on zero: total gain per position, in currency and as a share of its average balance. */
export function GainBars({ lines, block }: { lines: PositionLine[]; /** Dashboard block its rows are hidden from. */ block: string }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const hiding = useHiding()
  const sorted = lines.filter((l) => !hiding?.hidden.has(rowKey(block, l.positionId))).sort((a, b) => num(b.totalGain) - num(a.totalGain))
  const max = Math.max(1, ...sorted.map((l) => Math.abs(num(l.totalGain))))
  return (
    <div className="pos-bars">
      {sorted.map((l) => {
        const g = num(l.totalGain)
        const w = (Math.abs(g) / max) * 50
        return (
          <div key={l.positionId} className="pos-bar">
            <div style={{ minWidth: 0 }}><p className="nm">{l.assetName}</p><p className="small muted">{l.accountName}</p></div>
            <div className="gain-bar" aria-hidden="true">
              <span className="axis" />
              <span style={{ left: g >= 0 ? '50%' : `${50 - w}%`, width: `${w}%`, background: g >= 0 ? 'var(--gain)' : 'var(--loss)' }} />
            </div>
            <div className={`num ${tone(g)}`} style={{ textAlign: 'right' }}>
              <p style={{ fontWeight: 500 }}>{fmt.signedMoney(g)}</p>
              <p className="small" title={t('dash.totalGainPctHint')}>{fmt.pct(l.totalGainPct)}</p>
            </div>
            <HideButton row id={rowKey(block, l.positionId)} label={`${l.accountName} › ${l.assetName}`} />
          </div>
        )
      })}
    </div>
  )
}
