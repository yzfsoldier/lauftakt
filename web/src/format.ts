import { locale } from './lang'

/** Dieselbe Schreibweise wie in der App. Gerundet wird mit ganzen Zahlen, damit beide dasselbe zeigen. */
const two = (n: number) => String(n).padStart(2, '0')

export const km = (meters: number) => (Math.round(meters / 10) / 100).toLocaleString(locale, { minimumFractionDigits: 2, useGrouping: false })

export const pace = (seconds: number) => `${Math.floor(seconds / 60)}:${two(seconds % 60)}`

export function duration(ms: number) {
  const s = Math.floor(ms / 1000)
  const rest = two(s % 60)
  return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${rest}` : `${Math.floor(s / 60)}:${rest}`
}

export const decimal = (value: number, digits: number) =>
  value.toLocaleString(locale, { minimumFractionDigits: digits, maximumFractionDigits: digits })

export const bytes = (n: number) => (n < 1e6 ? `${decimal(n / 1e3, 0)} KB` : n < 1e9 ? `${decimal(n / 1e6, 1)} MB` : `${decimal(n / 1e9, 1)} GB`)

export function slope(percent: number) {
  const n = Math.round(percent)
  return n > 0 ? `+${n} %` : n < 0 ? `−${-n} %` : '0 %'
}

/** Alle Zeiten in der Zeitzone des Kontos, auch wenn der Browser in einer anderen steht. */
export const dateTime = (ms: number, timeZone: string) =>
  new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit', timeZone }).format(ms)

export const month = (ms: number, timeZone: string) =>
  new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone }).format(ms)

/** Ein Tag wie 2026-12-30, ohne Uhrzeit und damit ohne Zeitzone. */
export const day = (date: string) =>
  new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${date}T00:00:00Z`))
