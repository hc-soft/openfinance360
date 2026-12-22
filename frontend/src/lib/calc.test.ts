import { describe, expect, it } from 'vitest'
import { calc, isCalculation, roundTo } from './calc'

describe('calc', () => {
  it('computes with the usual precedence, parentheses and signs', () => {
    expect(calc('45.90+12*2')).toBeCloseTo(69.9)
    expect(calc('(10+5)/2')).toBe(7.5)
    expect(calc('100-20-5')).toBe(75)
    expect(calc('100/4/5')).toBe(5)
    expect(calc('-50')).toBe(-50)
    expect(calc('3*-2')).toBe(-6)
    expect(calc('12 × 2 ÷ 3')).toBe(8)
  })
  it('accepts a decimal comma or point, and grouped thousands', () => {
    expect(calc('45,90')).toBe(45.9)
    expect(calc('1 234,50')).toBe(1234.5)
    expect(calc('1.234,50')).toBe(1234.5)
    expect(calc('1,234.50')).toBe(1234.5)
    expect(calc('1,500')).toBe(1.5)
    expect(calc('1,500', true)).toBe(1500)
    expect(calc('1,5', true)).toBe(1.5)
  })
  it('is null when empty, incomplete or invalid', () => {
    for (const s of ['', ' ', '12+', '(1+2', '1+2)', '5/0', 'abc', '1..2', '1,2,3']) expect(calc(s)).toBeNull()
  })
})

it('tells a calculation from a signed number', () => {
  expect(isCalculation('-50')).toBe(false)
  expect(isCalculation('45,90')).toBe(false)
  expect(isCalculation('50-2')).toBe(true)
})

it('rounds half away from zero without binary noise', () => {
  expect(roundTo(1.005, 2)).toBe(1.01)
  expect(roundTo(-1.005, 2)).toBe(-1.01)
  expect(roundTo(0.1 + 0.2, 2)).toBe(0.3)
  expect(roundTo(10 / 3, 2)).toBe(3.33)
})
