import type { Course } from './api'

export interface Axis { min: number; max: number; ticks: number[] }

/** Wie in der App: Einzelne Ausreißer (Ampel, Start) sollen das Diagramm nicht zusammendrücken. */
export function axis(values: number[], include: number[], steps: number[]): Axis {
  const sorted = [...values].sort((a, b) => a - b)
  const at = (part: number) => sorted[Math.floor((sorted.length - 1) * part)]
  let low = at(0.02)
  let high = at(0.98)
  for (const value of include) {
    low = Math.min(low, value)
    high = Math.max(high, value)
  }
  const step = steps.find((s) => (high - low) / s <= 4) ?? steps[steps.length - 1]
  const min = Math.floor(low / step) * step
  const max = Math.max(Math.ceil(high / step) * step, min + step)
  const ticks = []
  for (let tick = min; tick <= max; tick += step) ticks.push(tick)
  return { min, max, ticks }
}

/** Achse in Kilometern, die bei 0 beginnt. */
export function distanceAxis(highest: number): { top: number; ticks: number[] } {
  const step = [1, 2, 5, 10, 20, 50, 100, 200, 500, 1000].find((s) => highest / s <= 4) ?? 2000
  const top = Math.max(Math.ceil(highest / step), 1) * step
  return { top, ticks: Array.from({ length: top / step + 1 }, (_, i) => i * step) }
}

export const ALTITUDE_STEPS = [5, 10, 20, 50, 100, 200, 500]

export const known = (values: (number | null)[]) => values.filter((v): v is number => v !== null)

/** Stelle des Laufs, die [meters] am nächsten liegt; die Entfernungen steigen. */
export function nearest(distances: number[], meters: number) {
  let low = 0
  let high = distances.length - 1
  while (low < high) {
    const middle = (low + high) >> 1
    if (distances[middle] < meters) low = middle + 1
    else high = middle
  }
  return low > 0 && meters - distances[low - 1] < distances[low] - meters ? low - 1 : low
}

/** Ab 10 % Abweichung ist die volle Farbe erreicht. Fest, damit Läufe vergleichbar bleiben. */
const SPREAD = 0.1
const LIGHT = { slow: [0x15, 0x57, 0xc0], middle: [0x12, 0xa0, 0x6a], fast: [0xd6, 0x3a, 0x0f] }
/** Für die dunkle Karte. */
const DARK = { slow: [0x4c, 0x9b, 0xff], middle: [0x4f, 0xd3, 0x9a], fast: [0xff, 0x8a, 0x3d] }

/** Ordnet jedem Tempo eine Farbe zu, wie in der App (PaceScale.kt): Mitte ist das Zieltempo, sonst das mittlere Tempo. */
export function paceScale(course: Course, dark = false) {
  const colors = dark ? DARK : LIGHT
  const middle = (values: (number | null)[]) => {
    const sorted = known(values).sort((a, b) => a - b)
    return sorted[sorted.length >> 1]
  }
  const target = middle(course.targetPace)
  const center = target ?? middle(course.pace)
  if (center === undefined) return null
  const color = (pace: number | null) => {
    if (pace === null) return '#7b8186'
    const position = Math.max(-1, Math.min(1, (center / pace - 1) / SPREAD))
    const end = position < 0 ? colors.slow : colors.fast
    return `rgb(${colors.middle.map((m, i) => Math.round(m + (end[i] - m) * Math.abs(position))).join(',')})`
  }
  return {
    hasTarget: target !== undefined, center: Math.round(center),
    slow: Math.round(center / (1 - SPREAD)), fast: Math.round(center / (1 + SPREAD)), color,
  }
}
