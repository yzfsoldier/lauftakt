export type Place = [latitude: number, longitude: number]
export interface PlacedTile { z: number; x: number; y: number; left: number; top: number }

const TILE = 256
const MAX_ZOOM = 17
const MARGIN = 22

/** Gegenstück zu RouteLine.encode in handy/kern. */
export function places(text: string): Place[] {
  const steps: number[] = []
  let value = 0
  let shift = 0
  for (const char of text) {
    const bits = char.charCodeAt(0) - 63
    value |= (bits & 31) << shift
    shift += 5
    if (bits < 32) {
      steps.push(value & 1 ? ~(value >> 1) : value >> 1)
      value = shift = 0
    }
  }
  const line: Place[] = []
  let [latitude, longitude] = [0, 0]
  for (let i = 0; i + 1 < steps.length; i += 2) line.push([(latitude += steps[i]) / 1e5, (longitude += steps[i + 1]) / 1e5])
  return line
}

/** Passt die Strecke in die Fläche ein, wie RouteProjection in der App: Web-Mercator, Norden ist oben. */
export function view(line: Place[], width: number, height: number): { points: [number, number][]; tiles: PlacedTile[]; tileSize: number } {
  // Die ganze Welt von 0 bis 1.
  const world = line.map(([lat, lon]) => [(lon + 180) / 360, (1 - Math.asinh(Math.tan((lat * Math.PI) / 180)) / Math.PI) / 2])
  const [xs, ys] = [world.map((p) => p[0]), world.map((p) => p[1])]
  const [left, right, top, bottom] = [Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)]
  const size = Math.min((width - 2 * MARGIN) / Math.max(right - left, 1e-12), (height - 2 * MARGIN) / Math.max(bottom - top, 1e-12), TILE * 2 ** MAX_ZOOM)
  const [originX, originY] = [width / 2 - ((left + right) / 2) * size, height / 2 - ((top + bottom) / 2) * size]
  const z = Math.max(0, Math.min(MAX_ZOOM, Math.round(Math.log2(size / TILE))))
  const count = 2 ** z
  const tileSize = size / count
  // Nur die sichtbaren Kacheln; mehr abzurufen erlaubt OpenStreetMap nicht.
  const range = (origin: number, length: number) => {
    const first = Math.max(0, Math.floor(-origin / tileSize))
    const last = Math.min(count - 1, Math.floor((length - 1 - origin) / tileSize))
    return Array.from({ length: last - first + 1 }, (_, i) => first + i)
  }
  const tiles = range(originY, height).flatMap((y) => range(originX, width).map((x) => ({ z, x, y, left: originX + x * tileSize, top: originY + y * tileSize })))
  return { points: world.map(([x, y]) => [originX + x * size, originY + y * size]), tiles, tileSize }
}
