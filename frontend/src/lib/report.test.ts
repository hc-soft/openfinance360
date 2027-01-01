import { describe, expect, it } from 'vitest'
import type { Report, ReportFigures } from '../api/types'
import { changePct, reportRows, sheetRows } from './report'
import { toCsv, toXlsx } from './sheet'

const figures = (fromValue: number, toValue: number, income = 0): ReportFigures =>
  ({ fromValue, toValue, change: toValue - fromValue, flows: toValue - fromValue - income, gain: income, income, fees: 0, capital: 0, pct: income ? 0.05 : null })

const report: Report = {
  from: '2025-12-31', to: '2026-12-31', currency: 'EUR', view: 'NET',
  sections: [{ id: 1, name: '=Livret', figures: figures(100, 150, 5), lines: [{ positionId: 1, accountId: 1, accountName: '=Livret', assetName: 'Livret', figures: figures(100, 150, 5) }] }],
  financial: figures(100, 150, 5), properties: [], loans: [{ id: 2, name: 'Auto', kind: 'CAR', fromValue: 0, toValue: 40 }],
  totalFrom: 100, totalTo: 110, realEstateAvailable: true, realEstateIncluded: true, otherCurrencies: [], pendingRecompute: 0,
}
const names = { section: () => '=Livret', cards: 'Cards', financial: 'Financial', properties: 'Estate', loans: 'Loans', total: 'Net' }

describe('wealth report', () => {
  const rows = reportRows(report, names, true, true)

  it('lists sections, loans as debts and the totals', () => {
    // An account made of one support has no line of its own.
    expect(rows.map((r) => [r.kind, r.detail ?? r.label, r.to])).toEqual([
      ['section', '=Livret', 150], ['total', 'Financial', 150], ['group', 'Loans', -40], ['line', 'Auto', -40], ['total', 'Net', 110],
    ])
    expect(changePct(rows[0])).toBe(0.5)
    expect(changePct(rows[2])).toBeNull()
  })

  it('writes a CSV with decimal commas that a name cannot turn into a formula', () => {
    const lines = toCsv(sheetRows(rows, ['a', 'b'], false), 'fr').split('\r\n')
    expect(lines[1]).toBe("'=Livret;;100,00;150,00;50,00;50,00 %;45,00;5,00;0,00;5,00 %")
  })

  it('writes an xlsx archive', () => {
    const bytes = toXlsx(sheetRows(rows, ['a', 'b'], false), 'Report', [20, 20])
    expect([...bytes.slice(0, 4)]).toEqual([0x50, 0x4b, 3, 4])
    const text = new TextDecoder().decode(bytes)
    expect(text).toContain('<t xml:space="preserve">=Livret</t>')
    expect(text).toContain('<v>150</v>')
  })
})
