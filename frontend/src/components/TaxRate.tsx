import { useTranslation } from 'react-i18next'
import type { Dec } from '../api/types'
import { useApp } from '../lib/app'
import { num } from '../lib/format'
import { Field } from './Ui'

/** French rates on interest: exempt livrets, life insurance, home savings (PEL, CEL), flat tax. */
const PRESETS = [['exempt', 0], ['lifeInsurance', 0.172], ['homeSavings', 0.3], ['flatTax', 0.314]] as const

/** Tax and social charges withheld on interest; empty = the rate inherited from [fallback]. */
export function TaxRateField({ value, fallback, fromType, disabled, onChange }: {
  value: Dec | null | undefined; fallback?: Dec | null; fromType?: boolean; disabled?: boolean; onChange: (rate: number | null) => void
}) {
  const app = useApp()
  const { t } = useTranslation()
  const pct = (rate: number) => app.fmt.number(rate * 100, 1) + ' %'
  const inherited = num(fallback ?? app.workspace?.socialChargesRate ?? 0.172)
  const inheritedLabel = t(fromType ? 'tax.fromType' : 'tax.fromWorkspace', { rate: pct(inherited) })
  const current = value == null ? '' : String(num(value))
  return (
    <div className="row">
      <Field label={t('tax.kind')} hint={t('tax.hint')}>
        <select disabled={disabled} value={value == null ? '' : PRESETS.some(([, r]) => String(r) === current) ? current : 'custom'}
          onChange={(e) => { if (e.target.value !== 'custom') onChange(e.target.value === '' ? null : Number(e.target.value)) }}>
          <option value="">{inheritedLabel}</option>
          {PRESETS.map(([key, rate]) => <option key={key} value={String(rate)}>{t(`tax.${key}`, { rate: pct(rate) })}</option>)}
          <option value="custom" disabled>{t('tax.custom')}</option>
        </select>
      </Field>
      <Field label={t('tax.rate')}>
        <input type="number" step="any" min={0} max={100} disabled={disabled} placeholder={pct(inherited)}
          value={value == null ? '' : +(num(value) * 100).toFixed(4)}
          onChange={(e) => onChange(e.target.value === '' ? null : Number((Number(e.target.value) / 100).toFixed(6)))} />
      </Field>
    </div>
  )
}
