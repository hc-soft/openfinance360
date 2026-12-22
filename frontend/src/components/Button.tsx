import type { ComponentProps } from 'react'
import { Icon } from './Icons'

export type IconName = keyof typeof Icon

/**
 * Text button of the app, always with an icon before its text.
 * As with a plain `<button>`, it submits the form it is in unless `type="button"` is given.
 */
export function Button({ icon, primary, ghost, danger, small, className, children, ...rest }: ComponentProps<'button'> & {
  icon: IconName
  /** Main action of its area. */ primary?: boolean
  /** Without border or background. */ ghost?: boolean
  /** Deletes something. */ danger?: boolean
  small?: boolean
}) {
  const Drawing = Icon[icon]
  const cls = ['btn', primary && 'primary', ghost && 'ghost', danger && 'danger', small && 'small', className].filter(Boolean).join(' ')
  return <button className={cls} {...rest}><Drawing />{children}</button>
}

/** Icon-only button for the actions of a list row; `label` is its tooltip and accessible name. */
export function IconButton({ icon, label, danger, ...rest }: Omit<ComponentProps<'button'>, 'className' | 'children'> & {
  icon: IconName
  label: string
  danger?: boolean
}) {
  const Drawing = Icon[icon]
  return <button type="button" className={`icon-btn sm${danger ? ' danger' : ''}`} aria-label={label} title={label} {...rest}><Drawing /></button>
}
