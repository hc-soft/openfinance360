import { describe, expect, it } from 'vitest'
import en from './locales/en.json'
import fr from './locales/fr.json'
import es from './locales/es.json'
import de from './locales/de.json'

const keys = (o: object, p = ''): string[] =>
  Object.entries(o).flatMap(([k, v]) => (v && typeof v === 'object' ? keys(v, `${p}${k}.`) : [`${p}${k}`]))
const vars = (s: string) => (s.match(/{{\w+}}/g) ?? []).sort().join()

describe('translations', () => {
  const reference = keys(en).sort()
  it.each([['fr', fr], ['es', es], ['de', de]])('%s has exactly the English keys and placeholders', (_, file) => {
    expect(keys(file).sort()).toEqual(reference)
    const get = (o: object, k: string) => k.split('.').reduce((a: any, p) => a[p], o) as string
    for (const k of reference) expect(vars(get(file, k)), k).toBe(vars(get(en, k)))
  })
})
