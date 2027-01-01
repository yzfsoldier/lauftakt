<script lang="ts">
  import { tr } from './lang'
  import type { Course } from './api'
  import { ALTITUDE_STEPS, axis, known, nearest } from './chart'
  import { km, slope } from './format'

  interface Props {
    name: string; course: Course; values: (number | null)[]; steps: number[]; unit: string; hint: string; missing?: string
    format: (value: number) => string; average: number | null; lowOnTop?: boolean; relief?: boolean
    /** Zielbereich als Anteil um das Zieltempo */
    tolerance?: number
    /** Stelle, auf die gerade gezeigt wird; gemeinsam mit den anderen Diagrammen und der Karte */
    picked: number | null
  }
  let {
    name, course, values, steps, unit, hint, missing = tr('kein Messwert', 'no reading'), format, average, lowOnTop = false, relief = true, tolerance,
    picked = $bindable(),
  }: Props = $props()

  const HEIGHT = 220
  const TOP = 8
  const BOTTOM = HEIGHT - 24
  const LEFT = 44
  let width = $state(600)

  const total = $derived(Math.max(course.distanceM[course.distanceM.length - 1] ?? 0, 1))
  const zone = $derived(
    tolerance === undefined ? [] : course.targetPace.flatMap((t, i) => (t === null ? [] : [{ i, from: t / (1 + tolerance), to: t / (1 - tolerance) }])),
  )
  const scale = $derived(axis(known(values), [...zone.flatMap((z) => [z.from, z.to]), ...(average === null ? [] : [average])], steps))
  const heights = $derived(relief ? known(course.altitudeM) : [])
  const heightScale = $derived(heights.length > 1 ? axis(heights, [], ALTITUDE_STEPS) : null)

  const x = (meters: number) => LEFT + ((width - LEFT) * meters) / total
  const y = (value: number) => {
    const part = (value - scale.min) / (scale.max - scale.min)
    return lowOnTop ? TOP + part * (BOTTOM - TOP) : BOTTOM - part * (BOTTOM - TOP)
  }
  const point = (px: number, py: number) => `${px.toFixed(1)},${py.toFixed(1)}`

  /** Lücken bleiben Lücken. */
  const line = $derived.by(() => {
    let path = ''
    let drawing = false
    values.forEach((v, i) => {
      if (v !== null) path += (drawing ? 'L' : 'M') + point(x(course.distanceM[i]), y(v))
      drawing = v !== null
    })
    return path
  })
  /** Gleiche Form und Höhe wie im Höhendiagramm. Eine zweite Achse würde nur verwirren. */
  const profile = $derived.by(() => {
    if (!heightScale) return ''
    return course.altitudeM
      .flatMap((h, i) => {
        if (h === null) return []
        const part = Math.max(0, Math.min(1, (h - heightScale.min) / (heightScale.max - heightScale.min)))
        return [point(x(course.distanceM[i]), BOTTOM - part * (BOTTOM - TOP))]
      })
      .join('L')
  })
  const profileEnds = $derived.by(() => {
    const at = course.distanceM.filter((_, i) => course.altitudeM[i] !== null)
    return at.length ? [x(at[0]), x(at[at.length - 1])] : [0, 0]
  })
  const band = $derived(
    zone.length > 1
      ? `M${[...zone.map((z) => point(x(course.distanceM[z.i]), y(z.from))), ...[...zone].reverse().map((z) => point(x(course.distanceM[z.i]), y(z.to)))].join('L')}Z`
      : '',
  )
  const kilometers = $derived.by(() => {
    const step = [50, 100, 250, 500, 1000, 2000, 5000, 10000].find((s) => total / s <= Math.max(3, width / 90)) ?? 20000
    const ticks = []
    for (let at = step; x(at) <= width - 16; at += step) ticks.push({ at, label: step < 1000 ? km(at) : String(at / 1000) })
    return ticks
  })
  const value = $derived(picked === null ? null : values[picked])
  const steepness = $derived(picked === null ? null : course.slope[picked])

  function pick(event: PointerEvent) {
    const box = (event.currentTarget as Element).getBoundingClientRect()
    picked = nearest(course.distanceM, ((event.clientX - box.left - LEFT) / (box.width - LEFT)) * total)
  }
  function step(event: KeyboardEvent) {
    const by = { ArrowLeft: -1, ArrowRight: 1 }[event.key]
    if (event.key === 'Escape') picked = null
    if (!by) return
    event.preventDefault()
    picked = Math.max(0, Math.min(values.length - 1, (picked ?? (by > 0 ? -1 : values.length)) + by))
  }
</script>

{#if known(values).length < 2}
  <p class="soft">{tr('Zu wenige Messwerte für ein Diagramm', 'Too few readings for a chart')}</p>
{:else}
  <div class="soft">
    <p aria-live="polite">
      {#if picked === null}{hint}{:else}{tr(`Bei ${km(course.distanceM[picked])} km:`, `At ${km(course.distanceM[picked])} km:`)} <b>{value === null ? missing : `${format(value)} ${unit}`}</b>{/if}
    </p>
    {#if average !== null}<p>{tr(`Gestrichelt: Ø ${format(average)} ${unit}`, `Dashed: Ø ${format(average)} ${unit}`)}</p>{/if}
    {#if heightScale}
      <p>
        {tr(`Grau: Höhenprofil, ${steepness === null ? `${Math.round(Math.min(...heights))} bis ${Math.round(Math.max(...heights))} m` : `hier ${slope(steepness)} Steigung`}`, `Grey: elevation, ${steepness === null ? `${Math.round(Math.min(...heights))} to ${Math.round(Math.max(...heights))} m` : `gradient here ${slope(steepness)}`}`)}
      </p>
    {/if}
  </div>
  <!-- svelte-ignore a11y_no_noninteractive_tabindex, a11y_no_noninteractive_element_interactions -->
  <div
    class="chart" role="application" aria-label={tr(`Diagramm ${name} über ${km(total)} km. Mit den Pfeiltasten Werte ablesen.`, `${name} chart over ${km(total)} km. Use the arrow keys to read values.`)} tabindex="0" bind:clientWidth={width}
    onpointermove={(e) => (e.pointerType === 'mouse' || e.buttons > 0) && pick(e)} onpointerdown={pick}
    onpointerleave={(e) => e.pointerType === 'mouse' && (picked = null)} onkeydown={step}
  >
    <svg {width} height={HEIGHT} aria-hidden="true">
      {#if profile}
        <path class="hill" d="M{profile}L{profileEnds[1]},{BOTTOM}L{profileEnds[0]},{BOTTOM}Z" />
        <path class="ridge" d="M{profile}" />
      {/if}
      {#each scale.ticks as tick (tick)}
        <line class="grid" x1={LEFT} x2={width} y1={y(tick)} y2={y(tick)} />
        <text x={LEFT - 8} y={y(tick) + 4} text-anchor="end">{format(tick)}</text>
      {/each}
      <text x={LEFT} y={HEIGHT - 4}>0 km</text>
      {#each kilometers as { at, label } (at)}
        {#if x(at) > LEFT + 56}<text x={x(at)} y={HEIGHT - 4} text-anchor="middle">{label}</text>{/if}
      {/each}
      <svg x={LEFT} y={TOP} width={Math.max(0, width - LEFT)} height={BOTTOM - TOP} viewBox="{LEFT} {TOP} {Math.max(1, width - LEFT)} {BOTTOM - TOP}">
        {#if band}<path class="zone" d={band} />{/if}
        {#if average !== null}<line class="average" x1={LEFT} x2={width} y1={y(average)} y2={y(average)} />{/if}
        <path class="line" d={line} />
      </svg>
      {#if picked !== null}
        <line class="cursor" x1={x(course.distanceM[picked])} x2={x(course.distanceM[picked])} y1={TOP} y2={BOTTOM} />
        {#if value !== null}
          <circle cx={x(course.distanceM[picked])} cy={Math.max(TOP, Math.min(BOTTOM, y(value)))} r="6" />
        {/if}
      {/if}
    </svg>
  </div>
{/if}

<style>
  .chart { touch-action: pan-y; cursor: crosshair; }
  svg { display: block; overflow: visible; }
  svg svg { overflow: hidden; }
  text { fill: var(--soft); font-size: 12px; font-variant-numeric: tabular-nums; }
  path, line { fill: none; vector-effect: non-scaling-stroke; }
  .grid { stroke: var(--line); }
  .hill { fill: var(--relief); opacity: 0.2; }
  .ridge { stroke: var(--relief); stroke-width: 1.5; opacity: 0.6; }
  .zone { fill: var(--good); opacity: 0.22; }
  .average { stroke: var(--soft); stroke-width: 1.5; stroke-dasharray: 8 5; }
  .line { stroke: var(--accent); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
  .cursor { stroke: var(--ink); stroke-dasharray: 4 4; }
  circle { fill: var(--accent); stroke: var(--panel); stroke-width: 2; }
</style>
