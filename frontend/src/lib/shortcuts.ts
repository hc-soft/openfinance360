import { useEffect, useRef } from 'react'

/** Runs [action] when [key] is pressed alone on the page: not while typing in a field, nor over an open dialog. */
export function useShortcut(key: string, action: () => void, enabled = true) {
  const latest = useRef(action)
  useEffect(() => { latest.current = action })
  useEffect(() => {
    if (!enabled) return
    const h = (e: KeyboardEvent) => {
      if (e.key.toLowerCase() !== key || e.ctrlKey || e.metaKey || e.altKey || e.repeat || e.defaultPrevented) return
      const el = e.target as HTMLElement | null
      if (el?.closest?.('input, select, textarea, [contenteditable="true"]') || document.querySelector('dialog[open]')) return
      e.preventDefault()
      latest.current()
    }
    window.addEventListener('keydown', h)
    return () => window.removeEventListener('keydown', h)
  }, [key, enabled])
}
