/**
 * Value of what is typed in an amount field: a number or a small calculation (+ - * / and parentheses),
 * with a decimal comma or point. Null when it is empty, incomplete or not a calculation.
 * [groupedByComma]: "1,500" is one thousand five hundred (English), not one and a half.
 */
export function calc(text: string, groupedByComma = false): number | null {
  const s = text.replace(/[\s\u00a0\u202f']/g, '').replace(/[×x]/gi, '*').replace(/[÷:]/g, '/').replace(/[−–]/g, '-').replace(/^=/, '')
  let i = 0
  const number = (): number => {
    const m = /^[\d.,]+/.exec(s.slice(i))
    if (!m) return NaN
    i += m[0].length
    return parseNumber(m[0], groupedByComma)
  }
  const factor = (): number => {
    if (s[i] === '-') { i++; return -factor() }
    if (s[i] === '+') { i++; return factor() }
    if (s[i] !== '(') return number()
    i++
    const v = sum()
    return s[i++] === ')' ? v : NaN
  }
  const product = (): number => {
    let v = factor()
    while (s[i] === '*' || s[i] === '/') v = s[i++] === '*' ? v * factor() : v / factor()
    return v
  }
  const sum = (): number => {
    let v = product()
    while (s[i] === '+' || s[i] === '-') v = s[i++] === '+' ? v + product() : v - product()
    return v
  }
  if (!s) return null
  const v = sum()
  return i === s.length && Number.isFinite(v) ? v : null
}

function parseNumber(raw: string, groupedByComma: boolean): number {
  let n = raw
  if (n.includes(',') && n.includes('.')) {
    // Both separators: the last one is the decimal separator, the other groups thousands.
    const group = n.lastIndexOf(',') > n.lastIndexOf('.') ? '.' : ','
    n = n.split(group).join('')
  } else if (groupedByComma && /^\d{1,3}(,\d{3})+$/.test(n)) n = n.split(',').join('')
  n = n.replace(',', '.')
  return /^(\d+\.?\d*|\.\d+)$/.test(n) ? Number(n) : NaN
}

/** True when the text is a calculation, not just a number (a leading sign does not count). */
export const isCalculation = (text: string) => /[-+*/×÷x:−()]/i.test(text.trim().replace(/^[-+−=]/, ''))

/** Rounds away the binary noise of a calculation (0.1 + 0.2), half away from zero. */
export function roundTo(v: number, digits: number): number {
  const p = 10 ** digits
  return (Math.sign(v) * Math.round(Number((Math.abs(v) * p).toPrecision(15)))) / p || 0
}
