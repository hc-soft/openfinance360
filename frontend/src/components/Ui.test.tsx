import { describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import '../i18n'
import { useRef, useState } from 'react'
import { Collapsible, ColumnPicker, FormActions, InOut, Modal, MultiSelect, StickyTitle, useHiddenColumns } from './Ui'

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

function MultiHarness() {
  const [value, setValue] = useState<number[]>([])
  const options = [{ id: -1, label: 'Account A', group: 'Accounts' }, { id: -2, label: 'Account B', group: 'Accounts' }, { id: 3, label: 'Line C', group: 'Positions' }]
  return (
    <>
      <MultiSelect label="Pick" options={options} value={value} onChange={setValue} />
      <p data-testid="value">{[...value].sort().join(',')}</p>
    </>
  )
}

describe('MultiSelect', () => {
  it('selects and deselects everything, and a whole group from its header', async () => {
    render(<MultiHarness />)
    await userEvent.click(screen.getByRole('button', { name: /Pick/ }))
    await userEvent.click(screen.getByRole('button', { name: 'Select all' }))
    expect(screen.getByTestId('value')).toHaveTextContent('-1,-2,3')
    expect(screen.getByRole('button', { name: 'Select all' })).toBeDisabled()
    await userEvent.click(screen.getByRole('button', { name: 'Deselect all' }))
    expect(screen.getByTestId('value')).toHaveTextContent(/^$/)
    await userEvent.click(screen.getByRole('checkbox', { name: 'Accounts' }))
    expect(screen.getByTestId('value')).toHaveTextContent('-1,-2')
    await userEvent.click(screen.getByRole('checkbox', { name: 'Account B' }))
    const header = screen.getByRole('checkbox', { name: 'Accounts' }) as HTMLInputElement
    expect(header.indeterminate).toBe(true)
    await userEvent.click(header)
    expect(screen.getByTestId('value')).toHaveTextContent('-1,-2')
    await userEvent.click(header)
    expect(screen.getByTestId('value')).toHaveTextContent(/^$/)
  })
})

describe('Collapsible', () => {
  it('is closed by default, shows its summary and remembers when it is opened', async () => {
    localStorage.removeItem('test.fold')
    const { unmount } = render(<Collapsible id="fold" storageKey="test.fold" title="Settings" summary="15 years"><p>Body</p></Collapsible>)
    const toggle = screen.getByRole('button', { name: 'Settings' })
    expect(toggle).toHaveAttribute('aria-expanded', 'false')
    expect(screen.getByText('Body')).not.toBeVisible()
    expect(screen.getByText('15 years')).toBeInTheDocument()
    await userEvent.click(toggle)
    expect(toggle).toHaveAttribute('aria-expanded', 'true')
    expect(screen.getByText('Body')).toBeVisible()
    unmount()
    render(<Collapsible id="fold" storageKey="test.fold" title="Settings"><p>Body</p></Collapsible>)
    expect(screen.getByRole('button', { name: 'Settings' })).toHaveAttribute('aria-expanded', 'true')
  })
})

describe('StickyTitle', () => {
  it('stays hidden while the title is on screen and appears once it has scrolled above', () => {
    let cb: IntersectionObserverCallback = () => {}
    const observe = vi.fn()
    vi.stubGlobal('IntersectionObserver', class { constructor(c: IntersectionObserverCallback) { cb = c } observe = observe; disconnect = vi.fn() })
    function Harness() {
      const ref = useRef<HTMLHeadingElement>(null)
      return <><StickyTitle anchor={ref}><span>Compte courant</span></StickyTitle><h1 ref={ref}>Compte courant</h1></>
    }
    const { container } = render(<Harness />)
    const bar = container.querySelector('.sticky-title') as HTMLElement
    expect(observe).toHaveBeenCalledWith(screen.getByRole('heading', { level: 1 }))
    expect(bar).toHaveAttribute('data-shown', 'false')
    act(() => cb([{ isIntersecting: false, boundingClientRect: { top: -40 } } as unknown as IntersectionObserverEntry], {} as IntersectionObserver))
    expect(bar).toHaveAttribute('data-shown', 'true')
    act(() => cb([{ isIntersecting: false, boundingClientRect: { top: 900 } } as unknown as IntersectionObserverEntry], {} as IntersectionObserver))
    expect(bar).toHaveAttribute('data-shown', 'false')
    vi.unstubAllGlobals()
  })
})

describe('FormActions', () => {
  it('puts Cancel and Save in the dialog header and submits the form from there', async () => {
    const onSubmit = vi.fn()
    const onClose = vi.fn()
    const form = (saved: boolean) => (
      <Modal title="Edit" open onClose={onClose}>
        <form onSubmit={(e) => { e.preventDefault(); onSubmit() }}><input aria-label="Name" required /><FormActions saved={saved} /></form>
      </Modal>
    )
    const { rerender } = render(form(false))
    const save = screen.getByRole('button', { name: 'Save' })
    expect(save.closest('.modal-head')).not.toBeNull()
    expect(save.closest('form')).toBeNull()
    await userEvent.click(save)
    expect(onSubmit).not.toHaveBeenCalled()
    await userEvent.type(screen.getByLabelText('Name'), 'x{Enter}')
    expect(onSubmit).toHaveBeenCalledTimes(1)
    await userEvent.click(save)
    expect(onSubmit).toHaveBeenCalledTimes(2)
    rerender(form(true))
    expect(screen.getByRole('status')).toHaveTextContent('Saved')
    await userEvent.type(screen.getByLabelText('Name'), 'y')
    expect(screen.queryByRole('status')).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onClose).toHaveBeenCalledTimes(1)
  })
})
