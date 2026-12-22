import { describe, expect, it } from 'vitest'
import { formatIban, frenchRib } from './iban'

describe('IBAN', () => {
  it('is written in groups of four', () => {
    expect(formatIban('FR7630004000031234567890143')).toBe('FR76 3000 4000 0312 3456 7890 143')
    expect(formatIban('GB82 WEST12345698765432')).toBe('GB82 WEST 1234 5698 7654 32')
  })
  it('gives the parts of a French RIB, and nothing for another country', () => {
    expect(frenchRib('FR76 3000 4000 0312 3456 7890 143')).toEqual({ bank: '30004', branch: '00003', account: '12345678901', key: '43' })
    expect(frenchRib('GB82WEST12345698765432')).toBeNull()
  })
})
