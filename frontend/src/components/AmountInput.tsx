import { useEffect, useRef, useState, type InputHTMLAttributes } from 'react'
import { useTranslation } from 'react-i18next'
import { calc, isCalculation, roundTo } from '../lib/calc'

type Props = Omit<InputHTMLAttributes<HTMLInputElement>, 'value' | 'onChange' | 'type'> & {
  /** Plain number with a decimal point, or ''. */ value: string
  /** Called while typing with the computed number. An incomplete calculation keeps the last value and blocks the form. */
  onChange: (v: string) => void
  /** Decimals of a computed result. */ digits?: number
  allowNegative?: boolean
}

/** Amount field that also takes a calculation (45.90+12*2): the result shows while typing and replaces it on leaving the field. */
export function AmountInput({ value, onChange, digits = 2, allowNegative = false, onBlur, ...rest }: Props) {
  const { t, i18n } = useTranslation()
  const ref = useRef<HTMLInputElement>(null)
  const english = (i18n.resolvedLanguage ?? 'en') === 'en'
  // Cents are written in full (69.90).
  const show = (v: string) => {
    const s = digits === 2 && /\.\d$/.test(v) ? `${v}0` : v
    return english ? s : s.replace('.', ',')
  }
  const [draft, setDraft] = useState({ text: show(value), value })
  // Changed from outside (cleared for the next operation, line filled with the rest…): show that value.
  if (draft.value !== value) setDraft({ text: show(value), value })
  const { text } = draft
  const parsed = calc(text, english)
  const calculation = isCalculation(text)
  const result = parsed != null && calculation ? roundTo(parsed, digits) : parsed
  const problem = text.trim() === '' ? '' : result == null ? t('calc.invalid') : result < 0 && !allowNegative ? t('calc.negative') : ''
  useEffect(() => { ref.current?.setCustomValidity(problem) }, [problem])
  const type = (next: string) => {
    const n = calc(next, english)
    const v = next.trim() === '' ? '' : n == null ? value : String(isCalculation(next) ? roundTo(n, digits) : n)
    setDraft({ text: next, value: v })
    if (v !== value) onChange(v)
  }
  return (
    <span className="amount-input">
      <input {...rest} ref={ref} type="text" inputMode="decimal" autoComplete="off" value={text} aria-invalid={problem ? true : undefined}
        onChange={(e) => type(e.target.value)}
        onBlur={(e) => {
          if (result != null) setDraft({ text: show(String(result)), value })
          onBlur?.(e)
        }} />
      {calculation && result != null && <output className="calc-result num">= {show(String(result))}</output>}
    </span>
  )
}
