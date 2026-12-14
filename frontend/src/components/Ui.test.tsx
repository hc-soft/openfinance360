import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import '../i18n'
import { ColumnPicker, InOut, useHiddenColumns } from './Ui'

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

function PickerHarness() {
  const [hidden, setHidden] = useHiddenColumns('test.columns', ['b'])
  return (
    <>
      <ColumnPicker columns={[{ key: 'a', label: 'Alpha' }, { key: 'b', label: 'Beta' }]} hidden={hidden} onChange={setHidden} onReset={() => setHidden(['b'])} />
      <p data-testid="hidden">{hidden.join(',')}</p>
    </>
  )
}

describe('ColumnPicker', () => {
  it('shows and hides columns, keeps one shown, remembers the choice and resets to the defaults', async () => {
    localStorage.clear()
    const { unmount } = render(<PickerHarness />)
    await userEvent.click(screen.getByRole('button', { name: /Columns \(1\/2\)/ }))
    expect(screen.getByRole('checkbox', { name: 'Alpha' })).toBeChecked()
    expect(screen.getByRole('checkbox', { name: 'Alpha' })).toBeDisabled()
    await userEvent.click(screen.getByRole('checkbox', { name: 'Beta' }))
    await userEvent.click(screen.getByRole('checkbox', { name: 'Alpha' }))
    expect(screen.getByTestId('hidden')).toHaveTextContent('a')
    unmount()
    render(<PickerHarness />)
    expect(screen.getByTestId('hidden')).toHaveTextContent(/^a$/)
    await userEvent.click(screen.getByRole('button', { name: /Columns/ }))
    await userEvent.click(screen.getByRole('button', { name: 'Default columns' }))
    expect(screen.getByTestId('hidden')).toHaveTextContent(/^b$/)
  })
})
