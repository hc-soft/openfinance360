import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import '../i18n'
import { OperationTypeIcon } from './OperationTypeIcon'

const types: Record<string, { label: string; attributes: Record<string, unknown> }> = {
  DEPOSIT: { label: 'Deposit', attributes: { direction: 'IN' } },
  DIVIDEND: { label: 'Dividend', attributes: { direction: 'IN' } },
  GIFT: { label: 'Gift', attributes: { direction: 'IN' } },
}
vi.mock('../lib/app', () => ({
  useApp: () => ({ byCode: (_: string, code: string) => types[code], label: (v: { label: string }) => v.label }),
}))

describe('OperationTypeIcon', () => {
  it('names the type for the tooltip and screen readers', () => {
    render(<OperationTypeIcon op={{ operationTypeCode: 'DEPOSIT', transferId: null }} />)
    expect(screen.getByRole('img', { name: 'Deposit' })).toHaveAttribute('title', 'Deposit')
  })
  it('tells a linked operation', () => {
    render(<OperationTypeIcon op={{ operationTypeCode: 'DIVIDEND', transferId: 'x' as never }} />)
    expect(screen.getByRole('img', { name: /^Dividend · .+/ })).toHaveTextContent('↔')
  })
  it('draws a type added in Lists with the arrow of its direction', () => {
    const { container } = render(<><OperationTypeIcon op={{ operationTypeCode: 'GIFT', transferId: null }} /><OperationTypeIcon op={{ operationTypeCode: 'DEPOSIT', transferId: null }} /></>)
    const [gift, deposit] = container.querySelectorAll('svg')
    expect(gift.innerHTML).toBe(deposit.innerHTML)
  })
})
