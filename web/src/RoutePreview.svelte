<script lang="ts">
  import { tr } from './lang'
  import type { MapSource } from './api'
  import { places, view } from './route'

  // Kleine Karte für Listen. Gezeichnet wird erst, wenn sie fast zu sehen ist, damit nur nötige Kacheln geladen werden.
  let { route, source }: { route: string; source: MapSource | null } = $props()

  function show(canvas: HTMLCanvasElement) {
    let gone = false
    const watcher = new IntersectionObserver((entries) => {
      if (!entries.some((e) => e.isIntersecting)) return
      watcher.disconnect()
      void draw(canvas, () => gone)
    }, { rootMargin: '200px' })
    watcher.observe(canvas)
    return () => {
      gone = true
      watcher.disconnect()
    }
  }

  async function draw(canvas: HTMLCanvasElement, gone: () => boolean) {
    const line = places(route)
    const ground = canvas.previousElementSibling as HTMLCanvasElement
    const pen = canvas.getContext('2d')
    const tilePen = ground.getContext('2d')
    const [width, height] = [canvas.clientWidth, canvas.clientHeight]
    if (!pen || !tilePen || line.length < 2 || !width) return
    const sharp = Math.min(3, Math.max(1, devicePixelRatio))
    for (const layer of [ground, canvas]) {
      layer.width = Math.round(width * sharp)
      layer.height = Math.round(height * sharp)
    }
    const { points, tiles, tileSize } = view(line, width, height)
    const { color: accent, outlineColor: rim } = getComputedStyle(canvas)

    pen.setTransform(sharp, 0, 0, sharp, 0, 0)
    pen.lineCap = pen.lineJoin = 'round'
    pen.beginPath()
    points.forEach(([x, y]) => pen.lineTo(x, y))
    for (const [color, size] of [[rim, 7], [accent, 4]] as const) {
      pen.strokeStyle = color
      pen.lineWidth = size
      pen.stroke()
    }
    if (!source) return
    const load = (url: string) => new Promise<HTMLImageElement | null>((done) => {
      const image = new Image()
      // OpenStreetMap verlangt von Webseiten die Angabe, von welcher Seite der Abruf kommt.
      image.referrerPolicy = 'strict-origin-when-cross-origin'
      image.onload = () => done(image)
      image.onerror = () => done(null)
      image.src = url
    })
    const images = await Promise.all(tiles.map((t) => load(source.url.replace('{z}', `${t.z}`).replace('{x}', `${t.x}`).replace('{y}', `${t.y}`))))
    if (gone()) return
    tiles.forEach((tile, i) => {
      const image = images[i]
      if (!image) return
      // Beide Kanten runden, damit zwischen den Kacheln keine Fugen entstehen.
      const [left, top, right, bottom] = [tile.left, tile.top, tile.left + tileSize, tile.top + tileSize].map((v) => Math.round(v * sharp))
      tilePen.drawImage(image, left, top, right - left, bottom - top)
    })
  }
</script>

<span class={['map', source?.dark && 'dark', source?.invert && 'invert']} role="img" aria-label={source ? tr('Karte der Strecke', 'Map of the route') : tr('Umriss der Strecke', 'Outline of the route')}>
  <!-- Karte und Strecke getrennt, damit sich nur die Karte umkehren lässt. -->
  <canvas></canvas><canvas class="line" {@attach show}></canvas>
  {#if source}<small>{source.attribution}</small>{/if}
</span>

<style>
  .map { position: relative; display: block; overflow: hidden; border-radius: 12px; background: light-dark(#ece9e4, #dcd8d1); }
  /* Farben der Strecke und ihres Rands liest das Zeichnen von hier. */
  canvas { display: block; width: 100%; height: 100%; object-fit: cover; color: #b53a20; outline-color: #fff; }
  .line { position: absolute; inset: 0; }
  .dark { background: #2a3034; }
  .dark canvas { color: #ff8a6b; outline-color: #1d2225; }
  .invert canvas:first-child { filter: invert(1) hue-rotate(180deg); }
  small { position: absolute; right: 0; bottom: 0; padding: 1px 5px; background: #ffffffd9; color: #1b1d1f; font-size: 10px; line-height: 1.4; }
  .dark small { background: #1d2225d9; color: #f0f1f2; }
</style>
