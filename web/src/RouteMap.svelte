<script lang="ts">
  import { tr } from './lang'
  import L from 'leaflet'
  import 'leaflet/dist/leaflet.css'
  import type { Course, MapSource } from './api'
  import { nearest, paceScale } from './chart'

  let { course, source, picked = $bindable() }: { course: Course; source: MapSource | null; picked: number | null } = $props()

  const place = (i: number): L.LatLngTuple | null => {
    const latitude = course.latitude[i]
    const longitude = course.longitude[i]
    return latitude === null || longitude === null ? null : [latitude, longitude]
  }

  function show(node: HTMLElement) {
    // Auf dem Handy soll ein Wischen die Seite bewegen, nicht die Karte; zwei Finger bewegen und vergrößern sie.
    const touch = matchMedia('(pointer: coarse)').matches
    const map = L.map(node, { renderer: L.canvas({ padding: 0.5 }), scrollWheelZoom: false, dragging: !touch, zoomControl: false, attributionControl: false })
    L.control.zoom({ zoomInTitle: tr('Vergrößern', 'Zoom in'), zoomOutTitle: tr('Verkleinern', 'Zoom out') }).addTo(map)
    // Erst nach einem Klick, sonst bleibt man beim Scrollen der Seite in der Karte hängen.
    map.on('click', () => map.scrollWheelZoom.enable())
    map.on('mouseout', () => map.scrollWheelZoom.disable())
    let tiles: L.TileLayer | undefined
    if (source) {
      const link = document.createElement('a')
      Object.assign(link, { href: source.attributionUrl, textContent: source.attribution, target: '_blank', rel: 'noopener' })
      L.control.attribution({ prefix: false }).addAttribution(link.outerHTML).addTo(map)
      // OpenStreetMap verlangt von Webseiten die Angabe, von welcher Seite der Abruf kommt.
      tiles = L.tileLayer(source.url, { maxZoom: 19, referrerPolicy: 'strict-origin-when-cross-origin' }).addTo(map)
    }

    const stops = course.distanceM.map((_, i) => i).filter((i) => place(i))
    const route = stops.map((i) => place(i)!)
    const dark = !!source?.dark
    // Farben wie in der App: auf dunkler Karte hellere Linien mit dunklem Rand.
    const [ink, rim] = dark ? ['#f0f1f2', '#1d2225'] : ['#1b1d1f', '#fff']
    const scale = paceScale(course, dark)
    const last = route.length - 1
    // Je Teilstück die Farbe des Tempos an seinem Ende, grau im Stehen.
    const piece = (n: number, to: L.LatLngTuple) =>
      L.polyline([route[n], to], { color: scale?.color(course.pace[stops[n + 1]]) ?? '#7b8186', weight: 5, interactive: false }).addTo(map)
    const edge = source ? L.polyline([], { color: rim, weight: 9, interactive: false }).addTo(map) : undefined
    // Start und Ziel liegen oft aufeinander: Der Ring bleibt um den Punkt sichtbar.
    const start = L.circleMarker(route[0], { radius: 9, color: ink, weight: 3, fillColor: rim, fillOpacity: 1, interactive: false }).addTo(map)
    const finish = L.circleMarker(route[0], { radius: 6.5, color: rim, weight: 3, fillColor: ink, fillOpacity: 1, interactive: false }).addTo(map)
    const runner = L.circleMarker(route[0], { radius: 8, color: rim, weight: 3, fillColor: ink, fillOpacity: 1, interactive: false })
    const whole = L.latLngBounds(route)
    map.fitBounds(whole, { padding: [32, 32], maxZoom: 17 })

    let drawn = 0
    let tip: L.Polyline | undefined
    /** Zeichnet den Anteil [progress] der Strecke; der Punkt steht dort, wo der Läufer gerade ist. */
    function draw(progress: number) {
      const position = progress * last
      const reached = Math.min(Math.floor(position), last)
      const from = route[reached]
      const to = route[Math.min(reached + 1, last)]
      const at: L.LatLngTuple = [from[0] + (to[0] - from[0]) * (position - reached), from[1] + (to[1] - from[1]) * (position - reached)]
      edge?.setLatLngs([...route.slice(0, reached + 1), at])
      tip?.remove()
      for (; drawn < reached; drawn++) piece(drawn, route[drawn + 1])
      tip = reached < last ? piece(reached, at) : undefined
      start.bringToFront()
      finish.setLatLng(at).bringToFront()
      if (reached === last) finish.setRadius(5).setStyle({ stroke: false })
      if (map.hasLayer(runner)) runner.bringToFront()
    }

    // Wie in der App läuft die Strecke beim Öffnen einmal ab. Die Punkte haben gleiche Zeitabstände, der Läufer ist also
    // dort schneller, wo er es wirklich war. Längere Läufe dauern etwas länger, aber nie so lange, dass es stört.
    const playMs = Math.max(1800, Math.min(4000, course.distanceM[course.distanceM.length - 1] / 5 + 1500))
    let frame = 0
    let waiting: ReturnType<typeof setTimeout> | undefined
    function play() {
      if (frame) return
      clearTimeout(waiting)
      let began: number | undefined
      const next = (now: number) => {
        began ??= now
        const progress = Math.min(1, (now - began) / playMs)
        draw(progress)
        if (progress < 1) frame = requestAnimationFrame(next)
      }
      frame = requestAnimationFrame(next)
    }
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) draw(1)
    else {
      draw(0)
      // Erst die Karte, dann der Lauf; bei langsamem Netz aber nicht lange warten.
      tiles?.once('load', play)
      waiting = setTimeout(play, tiles ? 800 : 0)
    }

    map.on('mousemove', (event) => {
      let best = -1
      let distance = 24 // Pixel
      stops.forEach((i, n) => {
        const d = map.latLngToContainerPoint(route[n]).distanceTo(event.containerPoint)
        if (d < distance) [best, distance] = [i, d]
      })
      picked = best < 0 ? null : best
    })
    map.on('mouseout', () => (picked = null))

    const resize = new ResizeObserver(() => map.invalidateSize())
    resize.observe(node)
    $effect(() => {
      // Ohne GPS an dieser Stelle hilft die nächste bekannte.
      const at = picked === null ? null : (place(picked) ?? route[nearest(stops.map((i) => course.distanceM[i]), course.distanceM[picked])])
      if (at) runner.setLatLng(at).addTo(map).bringToFront()
      else runner.remove()
    })
    return () => {
      clearTimeout(waiting)
      cancelAnimationFrame(frame)
      resize.disconnect()
      map.remove()
    }
  }
</script>

<div class={['map', source?.dark && 'dark', source?.invert && 'invert']} {@attach show} role="img" aria-label={source ? tr('Karte der Strecke', 'Map of the route') : tr('Umriss der Strecke', 'Outline of the route')}></div>

<style>
  /* Eigene Ebene, damit die Bedienelemente der Karte nicht über der Kopfzeile liegen. */
  .map { isolation: isolate; height: clamp(280px, 46vh, 520px); border-radius: 20px; background: light-dark(#ece9e4, #dcd8d1); font: inherit; }
  .dark { background: #2a3034; }
  /* Kehrt die Helligkeit um und behält die Farbtöne, wie in der App. Strecke und Knöpfe liegen in anderen Ebenen. */
  .invert :global(.leaflet-tile-pane) { filter: invert(1) hue-rotate(180deg); }
  .dark :global(.leaflet-control-attribution) { background: #1d2225d9; color: #f0f1f2; }
  .dark :global(.leaflet-control-attribution a) { color: inherit; }
  .dark :global(.leaflet-bar a) { border-color: #3b4247; background: #1d2225; color: #f0f1f2; }
</style>
