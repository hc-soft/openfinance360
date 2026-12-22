/** FR7630004000031234567890143 -> FR76 3000 4000 0312 3456 7890 143 */
export const formatIban = (iban: string) => iban.replace(/\s/g, '').replace(/(.{4})(?=.)/g, '$1 ')

export interface FrenchRib { bank: string; branch: string; account: string; key: string }

/** The parts of a French RIB, which its IBAN contains (27 characters, France and Monaco); null for the other countries. */
export function frenchRib(iban: string): FrenchRib | null {
  const m = /^(?:FR|MC)\d{2}(\d{5})(\d{5})([A-Z0-9]{11})(\d{2})$/.exec(iban.replace(/\s/g, ''))
  return m && { bank: m[1], branch: m[2], account: m[3], key: m[4] }
}

/** Copies to the clipboard; also over plain HTTP, where the browser has no clipboard API. */
export async function copyText(text: string): Promise<boolean> {
  try {
    if (navigator.clipboard) { await navigator.clipboard.writeText(text); return true }
  } catch { /* refused: try the older way */ }
  const back = document.activeElement as HTMLElement | null
  const area = document.createElement('textarea')
  area.value = text
  area.style.cssText = 'position:fixed;opacity:0'
  // Outside an open dialog nothing can be selected.
  ;(document.querySelector('dialog[open]') ?? document.body).appendChild(area)
  area.select()
  try { return document.execCommand('copy') } catch { return false } finally { area.remove(); back?.focus() }
}
