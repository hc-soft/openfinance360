export function Mark({ size = 28, dark = false }: { size?: number; dark?: boolean }) {
  const [a, b, c] = dark ? ['#9CCBF7', '#5AA9F0', '#FFFFFF'] : ['#5AA9F0', '#1D5FD8', '#0B2545']
  return (
    <svg width={size} height={size} viewBox="0 0 120 120" aria-hidden="true">
      <g transform="skewX(-12) translate(14 0)">
        <line x1="45" y1="56" x2="45" y2="98" stroke={a} strokeWidth="4" strokeLinecap="round" />
        <rect x="37" y="64" width="16" height="28" rx="3" fill={a} />
        <line x1="69" y1="38" x2="69" y2="98" stroke={b} strokeWidth="4" strokeLinecap="round" />
        <rect x="61" y="46" width="16" height="44" rx="3" fill={b} />
        <line x1="93" y1="14" x2="93" y2="98" stroke={c} strokeWidth="4" strokeLinecap="round" />
        <rect x="85" y="22" width="16" height="66" rx="3" fill={c} />
      </g>
      <line x1="8" y1="70" x2="30" y2="70" stroke={a} strokeWidth="5" strokeLinecap="round" />
      <line x1="14" y1="84" x2="32" y2="84" stroke={a} strokeWidth="5" strokeLinecap="round" />
    </svg>
  )
}

export function Wordmark() {
  return (
    <span className="wordmark">
      Open<b>Finance</b>
      <b className="n360">360</b>
    </span>
  )
}

export function Logo() {
  const dark = document.documentElement.dataset.theme === 'dark'
  return (
    <div className="brand">
      <Mark dark={dark} />
      <Wordmark />
    </div>
  )
}
