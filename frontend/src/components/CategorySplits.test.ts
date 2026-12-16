import { describe, expect, it } from 'vitest'
import { splitsBody } from './CategorySplits'

describe('splitsBody', () => {
  it('sends one line without amount: it takes the operation amount', () => {
    expect(splitsBody([{ categoryId: 3, amount: '', memo: '' }], -80)).toEqual([{ categoryId: 3, amount: null, memo: null }])
  })
  it('signs lines like the operation; a negative line goes the other way; an empty last line takes the rest', () => {
    expect(splitsBody([
      { categoryId: 1, amount: '95', memo: '' },
      { categoryId: 2, amount: '-15', memo: 'refund' },
      { categoryId: null, amount: '', memo: 'rest' },
    ], -100)).toEqual([
      { categoryId: 1, amount: -95, memo: null },
      { categoryId: 2, amount: 15, memo: 'refund' },
      { categoryId: null, amount: -20, memo: 'rest' },
    ])
  })
  it('sends no line when nothing is chosen', () => {
    expect(splitsBody([{ categoryId: null, amount: '', memo: '' }], 10)).toEqual([])
  })
})
