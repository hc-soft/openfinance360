import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useGet } from '../api/hooks'
import { PERIODS, type Asset, type DetailedDashboard, type PeriodCode } from '../api/types'
import { ExpandChart, StackedChart } from '../components/Charts'
import { ChartZoom } from '../components/ChartZoom'
import { PeriodBar, usePeriodLabel } from '../components/Layout'
import { ColumnPicker, ErrorBox, Loading, MultiSelect, useHiddenColumns } from '../components/Ui'
import { scopeQuery, useApp } from '../lib/app'
import { CategoryFilter } from './Dashboard'
import { tone } from '../lib/format'

/** Periods shown in the per-asset table ("ALL" duplicates the total gain column). */
const TABLE_PERIODS = PERIODS.filter((p) => p !== 'ALL')
/** Columns hidden until the user picks them, to keep the table within the card. */
const DEFAULT_HIDDEN: string[] = ['1W', 'YTD', '3Y', '10Y'] satisfies PeriodCode[]
/** Columns that can be shown or hidden (the asset name always shows). */
const COLUMNS = ['value', 'weight', 'netDeposits', ...TABLE_PERIODS, 'totalGain', 'perf'] as const

export default function Detailed() {
  const app = useApp()
  const { t } = useTranslation()
  const period = usePeriodLabel(true)
  const [assets, setAssets] = useState<number[]>([])
  const [families, setFamilies] = useState<number[]>([])
  const [tags, setTags] = useState<number[]>([])
  const [hidden, setHidden] = useHiddenColumns('of360.detailed.hiddenColumns', DEFAULT_HIDDEN)
  const assetList = useGet<Asset[]>('/assets')
  const q = useGet<DetailedDashboard>(`/dashboard/detailed?${scopeQuery(app, { assets, families, tags })}`)
  const famOpts = (app.lists.FAMILY ?? []).map((f) => ({ id: -f.listValueId, label: app.label(f), group: t('filter.families') }))
  const assetOpts = (assetList.data ?? []).filter((a) => a.positionCount > 0).map((a) => ({ id: a.assetId, label: a.name, group: t('filter.assets') }))
  const sel = assets.length + families.length
  const d = q.data
  const show = (c: string) => !hidden.includes(c)
  const periods = TABLE_PERIODS.filter(show)
  const columnLabel = (c: string) => {
    if ((PERIODS as readonly string[]).includes(c)) return t('dash.gainOver', { period: t(`period.long.${c}`) })
    return ({ value: t('dash.value'), weight: t('dash.weight'), netDeposits: t('dash.netDeposits'), totalGain: t('dash.totalGain'), perf: t('dash.perf') } as Record<string, string>)[c]
  }
  return (
    <>
      <header className="page-head">
        <h1>{t('dash.detailedTitle')}</h1>
        <PeriodBar withEndDate>
          <MultiSelect label={sel ? t('filter.nAccounts', { count: sel }) : t('filter.allAssets')} options={[...famOpts, ...assetOpts]}
            value={[...families.map((f) => -f), ...assets]}
            onChange={(v) => { setFamilies(v.filter((x) => x < 0).map((x) => -x)); setAssets(v.filter((x) => x > 0)) }} />
          <CategoryFilter value={tags} onChange={setTags} />
        </PeriodBar>
      </header>
      <ErrorBox error={q.error} />
      {!d ? <Loading /> : (
        <>
          <ChartZoom>
            <section className="card">
              <div className="card-head">
                <h2>{t('dash.valueByFamily')}</h2>
                <div className="card-tools">
                  <span className="small muted">{period}</span>
                  <ExpandChart title={`${t('dash.valueByFamily')} · ${period}`}>
                    {(h) => <StackedChart series={d.valueByFamily} labelOf={(k) => app.label(app.byCode('FAMILY', k)) || k} height={h} />}
                  </ExpandChart>
                </div>
              </div>
              <StackedChart series={d.valueByFamily} labelOf={(k) => app.label(app.byCode('FAMILY', k)) || k} />
            </section>
          </ChartZoom>
          <section className="card flush perf-wrap">
            <div className="card-head">
              <h2>{t('dash.byAsset')}</h2>
              <ColumnPicker columns={COLUMNS.map((c) => ({ key: c, label: columnLabel(c) }))} hidden={hidden} onChange={setHidden}
                onReset={() => setHidden(DEFAULT_HIDDEN)} />
            </div>
            <div className="table-scroll">
              <table className="data num perf-table">
                <thead>
                  <tr>
                    <th>{t('positions.support')}</th>
                    {show('value') && <th>{t('dash.value')}</th>}
                    {show('weight') && <th>{t('dash.weight')}</th>}
                    {show('netDeposits') && <th>{t('dash.netDeposits')}</th>}
                    {periods.map((p) => <th key={p} className="period" title={t(`period.long.${p}`)}>{t(`period.${p}`)}</th>)}
                    {show('totalGain') && <th>{t('dash.totalGain')}</th>}
                    {show('perf') && <th>{t('dash.perf')}</th>}
                  </tr>
                </thead>
                <tbody>
                  {d.assets.map((r) => (
                    <tr key={r.assetId}>
                      <td className="name">{r.assetName}<span className="sub">{r.assetCode}{r.familyId ? ` · ${app.label(r.familyId)}` : ''}</span></td>
                      {show('value') && <td style={{ fontWeight: 500 }}>{app.fmt.money(r.value)}</td>}
                      {show('weight') && <td className="muted">{app.fmt.pct(r.weight, false)}</td>}
                      {show('netDeposits') && <td className="muted">{app.fmt.money(r.netDeposits)}</td>}
                      {periods.map((p) => {
                        const g = r.gains[p]
                        return (
                          <td key={p} className={`period ${tone(g?.gain)}`}>
                            {app.fmt.signedMoney(g?.gain, undefined, 0, false)}
                            <span className="pct" title={t('dash.periodGainPctHint')}>{app.fmt.pct(g?.pct)}</span>
                          </td>
                        )
                      })}
                      {show('totalGain') && (
                        <td className={tone(r.totalGain)}>
                          {app.fmt.signedMoney(r.totalGain, undefined, 0, false)}
                          <span className="pct" title={t('dash.totalGainPctHint')}>{app.fmt.pct(r.totalGainPct)}</span>
                        </td>
                      )}
                      {show('perf') && <td className={tone(r.twr)}>{app.fmt.pct(r.twr)}</td>}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>
        </>
      )}
    </>
  )
}
