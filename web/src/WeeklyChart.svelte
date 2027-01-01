<script lang="ts">
  import { api, type Weekly } from './api'
  import { distanceAxis } from './chart'
  import { km } from './format'
  import { tr } from './lang'
  import type { Load } from './session'

  let { load }: { load: Load } = $props()
  const HEIGHT = 220
  const TOP = 8
  const BASE = HEIGHT - 28
  const LEFT = 36
  /** Platz neben der ersten und letzten Woche, damit kein Punkt angeschnitten wird. */
  const INSET = 8
  let count = $state(12)
  let weekly = $state.raw<Weekly>()
  let error = $state('')
  let width = $state(600)
  let picked = $state<number | null>(null)

  $effect(() => {
    const query = `/weekly?weeks=${count}`
    let current = true
    load(async () => {
      const found = await api<Weekly>('GET', query)
      // Eine langsamere frühere Antwort darf die neuere nicht überschreiben.
      if (current) [weekly, picked, error] = [found, null, '']
    }, (text) => current && (error = text))
    return () => (current = false)
  })

  const weeks = $derived(weekly?.weeks ?? [])
  const last = $derived(weeks.length - 1)
  const { top, ticks } = $derived(distanceAxis(Math.max(0, ...weeks.map((w) => w.distanceM)) / 1000))
  const gap = $derived((width - LEFT - 2 * INSET) / Math.max(1, last))
  const x = (i: number) => LEFT + INSET + gap * i
  const y = (value: number) => BASE - (value / top) * (BASE - TOP)
  const points = $derived(weeks.map((w, i) => `${x(i).toFixed(1)},${y(w.distanceM / 1000).toFixed(1)}`))
  /** Beschriftungen, die sich nicht überschneiden; Schriftbreite grob geschätzt. */
  const labels = $derived.by(() => {
    let free = 0
    return weeks.map((w, i) => {
      const half = w.label.length * 3.6
      if (x(i) - half < free || x(i) + half > width) return ''
      free = x(i) + half + 12
      return w.label
    })
  })
  const text = $derived.by(() => {
    if (picked === null || !weeks[picked]) return tr('Kilometer', 'Kilometres')
    const { name, distanceM, runs } = weeks[picked]
    return `${name}: ${runs ? `${km(distanceM)} km` : tr('kein Lauf', 'no run')}${runs > 1 ? ` · ${runs} ${tr('Läufe', 'runs')}` : ''}`
  })

  function pick(event: PointerEvent) {
    const at = event.clientX - (event.currentTarget as Element).getBoundingClientRect().left
    picked = Math.max(0, Math.min(last, Math.round((at - LEFT - INSET) / gap)))
  }
  function move(event: KeyboardEvent) {
    const by = { ArrowLeft: -1, ArrowRight: 1 }[event.key]
    if (event.key === 'Escape') picked = null
    if (!by) return
    event.preventDefault()
    picked = Math.max(0, Math.min(last, (picked ?? (by > 0 ? -1 : weeks.length)) + by))
  }
</script>

<section class="panel">
  <div class="head">
    <h2>{tr('Kilometer pro Woche', 'Kilometres per week')}</h2>
    {#if weekly && weekly.ranges.length > 1}
      <div class="ranges" role="group" aria-label={tr('Zeitraum des Diagramms', 'Chart period')}>
        {#each weekly.ranges as range (range)}<button aria-pressed={range === count} onclick={() => (count = range)}>{tr(`${range} Wochen`, `${range} weeks`)}</button>{/each}
      </div>
    {/if}
  </div>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if weekly}
    <p class="soft" aria-live="polite">{text}</p>
    <!-- svelte-ignore a11y_no_noninteractive_tabindex, a11y_no_noninteractive_element_interactions -->
    <div
      class="chart" role="application" aria-label={tr('Diagramm Kilometer pro Woche. Mit den Pfeiltasten Werte ablesen.', 'Chart of kilometres per week. Use the arrow keys to read values.')} tabindex="0" bind:clientWidth={width}
      onpointermove={(e) => (e.pointerType === 'mouse' || e.buttons > 0) && pick(e)} onpointerdown={pick} onpointerleave={(e) => e.pointerType === 'mouse' && (picked = null)} onkeydown={move}
    >
      <svg {width} height={HEIGHT} aria-hidden="true">
        {#each ticks as tick (tick)}
          <line class="grid" x1={LEFT} x2={width} y1={y(tick)} y2={y(tick)} />
          <text x={LEFT - 8} y={y(tick) + 4} text-anchor="end">{tick}</text>
        {/each}
        {#each labels as label, i (i)}{#if label}<text x={x(i)} y={HEIGHT - 4} text-anchor="middle">{label}</text>{/if}{/each}
        {#if picked !== null}<line class="cursor" x1={x(picked)} x2={x(picked)} y1={TOP} y2={BASE} />{/if}
        <path d="M{points.slice(0, last).join('L')}" />
        <!-- Die laufende Woche ist noch nicht fertig und soll nicht wie ein Einbruch aussehen. -->
        <path class="open" d="M{points.slice(-2).join('L')}" />
        {#each weeks as week, i (i)}
          {#if i === picked || i === last || gap >= 16}<circle class={{ now: i === last }} cx={x(i)} cy={y(week.distanceM / 1000)} r={i === picked ? 6 : 4} />{/if}
        {/each}
      </svg>
    </div>
    <p class="soft">{weekly.hint}</p>
  {/if}
</section>

<style>
  .head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; }
  .ranges { display: flex; flex-wrap: wrap; gap: 8px; }
  .chart { touch-action: pan-y; cursor: crosshair; }
  svg { display: block; overflow: visible; }
  text { fill: var(--soft); font-size: 12px; font-variant-numeric: tabular-nums; }
  .grid { stroke: var(--line); }
  .cursor { stroke: var(--ink); stroke-dasharray: 4 4; }
  path { fill: none; stroke: var(--accent); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
  .open { stroke-dasharray: 4 5; }
  circle { fill: var(--accent); stroke: var(--panel); stroke-width: 2; }
  .now { fill: var(--panel); stroke: var(--accent); }
</style>
