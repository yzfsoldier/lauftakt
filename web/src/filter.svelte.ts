import { language, locale, tr } from './lang'
import type { RunRow } from './api'
import { dateTime, month } from './format'

/** Auswahl im Verlauf, mit denselben Regeln wie in der App (RunFilter.kt in handy/kern). Bleibt erhalten, wenn man einen Lauf öffnet und zurückkehrt. */
export const filter = $state({ text: '', year: '', length: '' })

export function resetFilter() {
  filter.text = filter.year = filter.length = ''
}

/** Grenzen in Metern, etwas großzügig: Ein gemessener Zehner hat oft nur 9,95 km. */
export const LENGTHS = [
  { key: '0', label: tr('unter 5 km', 'under 5 km'), from: 0, to: 4950 },
  { key: '5', label: tr('5 bis 10 km', '5 to 10 km'), from: 4950, to: 9900 },
  { key: '10', label: tr('10 bis 21 km', '10 to 21 km'), from: 9900, to: 20900 },
  { key: '21', label: tr('ab Halbmarathon', 'half marathon and up'), from: 20900, to: Infinity },
]

export const year = (ms: number, timeZone: string) => new Intl.DateTimeFormat(locale, { year: 'numeric', timeZone }).format(ms)

/** Jedes Wort muss vorkommen: in Name, Ort, Datum, Wetter oder Notiz. */
export function select(runs: RunRow[], timezone: string) {
  const words = filter.text.toLocaleLowerCase(language).split(/\s+/).filter(Boolean)
  const length = LENGTHS.find((l) => l.key === filter.length)
  return runs.filter((run) => {
    if (filter.year && year(run.id, timezone) !== filter.year) return false
    if (length && (run.distanceM < length.from || run.distanceM >= length.to)) return false
    if (!words.length) return true
    const text = [run.name, dateTime(run.id, timezone), month(run.id, timezone), run.weather?.description, run.note].join(' ').toLocaleLowerCase(language)
    return words.every((word) => text.includes(word))
  })
}
