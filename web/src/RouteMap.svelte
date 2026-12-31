<script lang="ts">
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
    L.control.zoom({ zoomInTitle: 'Vergrößern', zoomOutTitle: 'Verkleinern' }).addTo(map)
    // Erst nach einem Klick, sonst bleibt man beim Scrollen der Seite in der Karte hängen.
    map.on('click', () => map.scrollWheelZoom.enable())
    map.on('mouseout', () => map.scrollWheelZoom.disable())
    if (source) {
      const link = document.createElement('a')
      Object.assign(link, { href: source.attributionUrl, textContent: source.attribution, target: '_blank', rel: 'noopener' })
      L.control.attribution({ prefix: false }).addAttribution(link.outerHTML).addTo(map)
      // OpenStreetMap verlangt von Webseiten die Angabe, von welcher Seite der Abruf kommt.
      L.tileLayer(source.url, { maxZoom: 19, referrerPolicy: 'strict-origin-when-cross-origin' }).addTo(map)
    }

    const stops = course.distanceM.map((_, i) => i).filter((i) => place(i))
    const route = stops.map((i) => place(i)!)
    const scale = paceScale(course)
    if (source) L.polyline(route, { color: '#fff', weight: 9, interactive: false }).addTo(map)
    // Je Teilstück die Farbe des Tempos an seinem Ende, grau im Stehen.
    stops.slice(1).forEach((i, n) => {
      L.polyline([route[n], route[n + 1]], { color: scale?.color(course.pace[i]) ?? '#7b8186', weight: 5, interactive: false }).addTo(map)
    })
    // Start und Ziel liegen oft aufeinander: Der Ring bleibt um den Punkt sichtbar.
    L.circleMarker(route[0], { radius: 9, color: '#1b1d1f', weight: 3, fillColor: '#fff', fillOpacity: 1, interactive: false }).addTo(map)
    L.circleMarker(route[route.length - 1], { radius: 5, stroke: false, fillColor: '#1b1d1f', fillOpacity: 1, interactive: false }).addTo(map)
    const runner = L.circleMarker(route[0], { radius: 8, color: '#fff', weight: 3, fillColor: '#1b1d1f', fillOpacity: 1, interactive: false })
    const whole = L.latLngBounds(route)
    map.fitBounds(whole, { padding: [32, 32], maxZoom: 17 })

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
      resize.disconnect()
      map.remove()
    }
  }
</script>

<div class="map" {@attach show} role="img" aria-label={source ? 'Karte der Strecke' : 'Umriss der Strecke'}></div>

<style>
  /* Eigene Ebene, damit die Bedienelemente der Karte nicht über der Kopfzeile liegen. */
  .map { isolation: isolate; height: clamp(280px, 46vh, 520px); border-radius: 20px; background: light-dark(#ece9e4, #dcd8d1); font: inherit; }
</style>
