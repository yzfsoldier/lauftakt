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
    const pen = canvas.getContext('2d')
    const [width, height] = [canvas.clientWidth, canvas.clientHeight]
    if (!pen || line.length < 2 || !width) return
    const sharp = Math.min(3, Math.max(1, devicePixelRatio))
    canvas.width = Math.round(width * sharp)
    canvas.height = Math.round(height * sharp)
    const { points, tiles, tileSize } = view(line, width, height)
    const accent = getComputedStyle(canvas).color

    const paint = (images: (HTMLImageElement | null)[]) => {
      pen.setTransform(1, 0, 0, 1, 0, 0)
      pen.clearRect(0, 0, canvas.width, canvas.height)
      tiles.forEach((tile, i) => {
        const image = images[i]
        if (!image) return
        // Beide Kanten runden, damit zwischen den Kacheln keine Fugen entstehen.
        const [left, top, right, bottom] = [tile.left, tile.top, tile.left + tileSize, tile.top + tileSize].map((v) => Math.round(v * sharp))
        pen.drawImage(image, left, top, right - left, bottom - top)
      })
      pen.setTransform(sharp, 0, 0, sharp, 0, 0)
      pen.lineCap = pen.lineJoin = 'round'
      pen.beginPath()
      points.forEach(([x, y]) => pen.lineTo(x, y))
      for (const [color, size] of [['#fff', 7], [accent, 4]] as const) {
        pen.strokeStyle = color
        pen.lineWidth = size
        pen.stroke()
      }
    }
    paint([])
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
    if (!gone()) paint(images)
  }
</script>

<span class="map" role="img" aria-label={source ? tr('Karte der Strecke', 'Map of the route') : tr('Umriss der Strecke', 'Outline of the route')}>
  <canvas {@attach show}></canvas>
  {#if source}<small>{source.attribution}</small>{/if}
</span>

<style>
  .map { position: relative; display: block; overflow: hidden; border-radius: 12px; background: light-dark(#ece9e4, #dcd8d1); }
  canvas { display: block; width: 100%; height: 100%; object-fit: cover; color: #b53a20; }
  small { position: absolute; right: 0; bottom: 0; padding: 1px 5px; background: #ffffffd9; color: #1b1d1f; font-size: 10px; line-height: 1.4; }
</style>
