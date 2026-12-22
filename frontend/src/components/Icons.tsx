// Thin line icons (18 px), drawn for this app.
export const P = { fill: 'none', stroke: 'currentColor', strokeWidth: 1.5, strokeLinecap: 'round' as const, strokeLinejoin: 'round' as const }
export const S = ({ children }: { children: React.ReactNode }) => (
  <svg width="18" height="18" viewBox="0 0 18 18" aria-hidden="true">{children}</svg>
)
export const Icon = {
  dashboard: () => <S><path {...P} d="M2.5 15.5h13M4 12.5l3.5-4 3 2.5 4-6" /></S>,
  detail: () => <S><path {...P} d="M3 3.5h12M3 7.5h12M3 11.5h7M3 15h5" /></S>,
  custom: () => <S><rect {...P} x="2.5" y="2.5" width="5.5" height="5.5" rx="1" /><rect {...P} x="10" y="2.5" width="5.5" height="5.5" rx="1" /><rect {...P} x="2.5" y="10" width="13" height="5.5" rx="1" /></S>,
  projection: () => <S><path {...P} d="M2.5 15.5h13M3.5 12l3.5-3 2.5 1.5L12 8" /><path {...P} strokeDasharray="1.6 1.8" d="M12 8l3.5-4.5M12 8l3.5-1.5" /></S>,
  accounts: () => <S><rect {...P} x="2" y="4" width="14" height="10.5" rx="1.5" /><path {...P} d="M2 7.5h14" /></S>,
  assets: () => <S><path {...P} d="M5 3v12M5 6h2.5v5H5M12 2v14M12 5h2.5v7H12" /></S>,
  assetTypes: () => <S><rect {...P} x="2.5" y="3" width="5.5" height="5.5" rx="1.2" /><rect {...P} x="10" y="3" width="5.5" height="5.5" rx="1.2" /><rect {...P} x="2.5" y="10.5" width="5.5" height="5" rx="1.2" /><path {...P} d="M10 13h5.5M12.75 10.5v5" /></S>,
  operations: () => <S><path {...P} d="M3 6h11l-3-3M15 12H4l3 3" /></S>,
  lists: () => <S><path {...P} d="M6.5 4.5h9M6.5 9h9M6.5 13.5h9" /><circle cx="3" cy="4.5" r="1" fill="currentColor" /><circle cx="3" cy="9" r="1" fill="currentColor" /><circle cx="3" cy="13.5" r="1" fill="currentColor" /></S>,
  users: () => <S><circle {...P} cx="7" cy="6" r="2.8" /><path {...P} d="M2 15.5c.6-2.8 2.6-4.3 5-4.3s4.4 1.5 5 4.3M12 3.5a2.6 2.6 0 0 1 0 5M14 11.5c1.1.5 1.8 1.8 2 4" /></S>,
  settings: () => <S><circle {...P} cx="9" cy="9" r="2.3" /><path {...P} d="M9 1.8v2M9 14.2v2M1.8 9h2M14.2 9h2M3.9 3.9l1.4 1.4M12.7 12.7l1.4 1.4M3.9 14.1l1.4-1.4M12.7 5.3l1.4-1.4" /></S>,
  home: () => <S><path {...P} d="M2.5 8.5 9 3l6.5 5.5M4 7.5v8h10v-8M7.5 15.5v-4.5h3v4.5" /></S>,
  bank: () => <S><path {...P} d="M2.5 7 9 3l6.5 4M3.5 7.5v6M7 7.5v6M11 7.5v6M14.5 7.5v6M2.5 15.5h13" /></S>,
  server: () => <S><rect {...P} x="2.5" y="3" width="13" height="5" rx="1" /><rect {...P} x="2.5" y="10" width="13" height="5" rx="1" /><path {...P} d="M5 5.5h.01M5 12.5h.01" /></S>,
  eye: () => <S><path {...P} d="M1.5 9s2.8-5 7.5-5 7.5 5 7.5 5-2.8 5-7.5 5-7.5-5-7.5-5z" /><circle {...P} cx="9" cy="9" r="2.2" /></S>,
  eyeOff: () => <S><path {...P} d="M1.5 9s2.8-5 7.5-5 7.5 5 7.5 5-2.8 5-7.5 5-7.5-5-7.5-5zM3 15 15 3" /></S>,
  chevron: () => <S><path {...P} d="M5 7l4 4 4-4" /></S>,
  columns: () => <S><rect {...P} x="2.5" y="3" width="13" height="12" rx="1.5" /><path {...P} d="M7 3v12M11 3v12" /></S>,
  menu: () => <S><path {...P} d="M3 5h12M3 9h12M3 13h12" /></S>,
  close: () => <S><path {...P} d="M4.5 4.5l9 9M13.5 4.5l-9 9" /></S>,
  expand: () => <S><path {...P} d="M10.5 3H15v4.5M15 3l-5 5M7.5 15H3v-4.5M3 15l5-5" /></S>,
  axisZero: () => <S><path {...P} d="M4 2.5v12h11.5M6.5 11l3-3.5 2 1.5 3.5-4.5" /><text x="0.5" y="17.5" fontSize="5" fill="currentColor" fontFamily="inherit">0</text></S>,
  trend: () => <S><path {...P} strokeWidth={1} d="M2.5 12l2-3 2 2.5 2.5-5 2 3.5 2.5-4 2 1.5" opacity={0.55} /><path {...P} strokeWidth={2} d="M2.5 12.5C6 11 10 8.5 15.5 5" /></S>,
  fullscreen: () => <S><path {...P} d="M2.5 6.5v-4h4M11.5 2.5h4v4M15.5 11.5v4h-4M6.5 15.5h-4v-4" /></S>,
  fullscreenExit: () => <S><path {...P} d="M6.5 2.5v4h-4M15.5 6.5h-4v-4M11.5 15.5v-4h4M2.5 11.5h4v4" /></S>,
  categories: () => <S><path {...P} d="M2.5 3.5h5l7.5 7.5-4.5 4.5L3 8V3.5z" /><circle cx="5.5" cy="6" r="1" fill="currentColor" /></S>,
  external: () => <S><path {...P} d="M10 3h5v5M15 3l-7 7M13 11v4H3V5h4" /></S>,
}
