import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, it, vi } from 'vitest'
import { Button, IconButton } from './Button'

it('shows an icon before the text, and submits its form like a plain button', async () => {
  const onSubmit = vi.fn((e: { preventDefault: () => void }) => e.preventDefault())
  render(<form onSubmit={onSubmit}><Button icon="check" primary small>Save</Button></form>)
  const button = screen.getByRole('button', { name: 'Save' })
  expect(button).toHaveClass('btn', 'primary', 'small')
  expect(button.firstElementChild?.tagName).toBe('svg')
  await userEvent.click(button)
  expect(onSubmit).toHaveBeenCalledOnce()
})

it('names an icon-only button for tooltips and screen readers, and never submits a form', async () => {
  const onSubmit = vi.fn()
  const onClick = vi.fn()
  render(<form onSubmit={onSubmit}><IconButton icon="trash" label="Delete" danger onClick={onClick} /></form>)
  const button = screen.getByRole('button', { name: 'Delete' })
  expect(button).toHaveAttribute('title', 'Delete')
  await userEvent.click(button)
  expect(onClick).toHaveBeenCalledOnce()
  expect(onSubmit).not.toHaveBeenCalled()
})
