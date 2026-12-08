import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import '../i18n'
import { InOut } from './Ui'

describe('InOut', () => {
  it('shows the direction with a pressed state and reports changes', async () => {
    const onChange = vi.fn()
    render(<InOut sign={1} onChange={onChange} />)
    const [inBtn, outBtn] = screen.getAllByRole('button')
    expect(inBtn).toHaveAttribute('aria-pressed', 'true')
    expect(outBtn).toHaveAttribute('aria-pressed', 'false')
    await userEvent.click(outBtn)
    expect(onChange).toHaveBeenCalledWith(-1)
  })
})
