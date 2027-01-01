import { duration, km } from './format'
import { tr } from './lang'

export function recordName({ kind, meters }: { kind: string; meters: number | null }): string {
  switch (kind) {
    case 'longest_run': return tr('Längster Lauf', 'Longest run')
    case 'best_week': return tr('Stärkste Woche', 'Best week')
    case 'week_streak': return tr('Wochen in Folge gelaufen', 'Weeks in a row with a run')
    case 'most_ascent': return tr('Meiste Höhenmeter', 'Most ascent')
    case 'best_on_target': return tr('Beste Tempotreue (ab 3 km)', 'Best pace accuracy (from 3 km)')
  }
  switch (meters) {
    case 1000: return tr('Schnellster Kilometer', 'Fastest kilometre')
    case 21098: return tr('Schnellster Halbmarathon', 'Fastest half marathon')
    case 42195: return tr('Schnellster Marathon', 'Fastest marathon')
    default: return tr(`Schnellste ${(meters ?? 0) / 1000} km`, `Fastest ${(meters ?? 0) / 1000} km`)
  }
}

export function recordValue(kind: string, value: number): string {
  switch (kind) {
    case 'best_time': return duration(value * 1000)
    case 'longest_run': case 'best_week': return `${km(value)} km`
    case 'most_ascent': return `${value} m`
    case 'best_on_target': return `${value} %`
    default: return String(value)
  }
}
