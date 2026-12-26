const paths = {
  arrow: 'M4 12h15m-6-6 6 6-6 6',
  down: 'M12 4v15m-6-6 6 6 6-6',
  external: 'M7 17 17 7M7 7h10v10',
  chevron: 'm9 18 6-6-6-6',
  back: 'm15 18-6-6 6-6',
  translate: 'M3 5h12M9 3v2m3 0c0 6-4 10-8 12m2-8c1 3 3 5 6 7m1 4 4-10 4 10m-6.8-3h5.6',
  reply: 'M20 11.5a7.5 7.5 0 0 1-7.5 7.5H6l1.4-2.7A7.5 7.5 0 1 1 20 11.5ZM9 11.5h.01m3.5 0h.01m3.5 0h.01',
  polish: 'm14 6 4 4M4 20l4-1 12-12a2.8 2.8 0 0 0-4-4L4 15l-1 5Zm12-3v4m-2-2h4',
  spark: 'M12 2c0 6 4 10 10 10-6 0-10 4-10 10 0-6-4-10-10-10 6 0 10-4 10-10Z',
  android: 'm7 6-2-3m12 3 2-3M3 16a9 9 0 0 1 18 0H3Zm5-4h.01m8 0h.01',
  menu: 'M4 8h16M4 16h16',
  close: 'm6 6 12 12M18 6 6 18',
  plus: 'M6 12h12m-6-6v12',
  phone: 'M8 3h8a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Zm3 15h2',
  target: 'M8 4H4v4m12-4h4v4M4 16v4h4m12-4v4h-4m-7-8h6m-3-3v6',
  key: 'M14 4a5 5 0 1 1-2.8 9.15L5 19.4H3v-3l5.8-5.8A5 5 0 0 1 14 4Zm2 4h.01',
  code: 'm8 7-5 5 5 5m8-10 5 5-5 5m-2-14-4 18',
  signal: 'M4 17v-2m4 2v-5m4 5V9m4 8V6m4 11V3',
  battery: 'M4 7h14v10H4zm14 3h2v4h-2M7 10v4m3-4v4m3-4v4',
  check: 'm5 12 4 4L19 6',
  pause: 'M9 5v14m6-14v14',
  play: 'm8 5 11 7-11 7V5Z',
} as const

export type IconName = keyof typeof paths

export function Icon({ name, size = 20 }: { name: IconName; size?: number }) {
  return <svg aria-hidden="true" width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round"><path d={paths[name]} /></svg>
}
