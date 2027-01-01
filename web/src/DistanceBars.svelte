<script lang="ts">
  import { tr } from './lang'
  import type { Bucket } from './api'
  import { km, pace } from './format'

  let { buckets }: { buckets: Bucket[] } = $props()
  const HEIGHT = 200
  const TOP = 8
  const BASE = HEIGHT - 24
  const LEFT = 36
  let width = $state(600)
  let picked = $state<number | null>(null)
  $effect(() => {
    void buckets
    picked = null
  })

  const highest = $derived(Math.max(...buckets.map((b) => b.summary.distanceM)) / 1000)
  const step = $derived([1, 2, 5, 10, 20, 50, 100, 200, 500, 1000].find((s) => highest / s <= 4) ?? 2000)
  const top = $derived(Math.max(Math.ceil(highest / step), 1) * step)
  const ticks = $derived(Array.from({ length: top / step + 1 }, (_, i) => i * step))
  const slot = $derived((width - LEFT) / buckets.length)
  const bar = $derived(Math.max(1, Math.min(slot - 2, slot * 0.7, 40)))
  const y = (value: number) => BASE - (value / top) * (BASE - TOP)
  /** Balken mit runden oberen Ecken. Auch sehr kurze Läufe sollen erkennbar bleiben. */
  function shape(bucket: Bucket, i: number) {
    const left = LEFT + slot * (i + 0.5) - bar / 2
    const upper = Math.min(y(bucket.summary.distanceM / 1000), BASE - 2)
    const r = Math.min(4, bar / 2, BASE - upper)
    return `M${left},${BASE}V${upper + r}q0,${-r} ${r},${-r}h${bar - 2 * r}q${r},0 ${r},${r}V${BASE}Z`
  }
  /** Beschriftungen, die sich nicht überschneiden; Schriftbreite grob geschätzt. */
  const labels = $derived.by(() => {
    let free = 0
    return buckets.map((b, i) => {
      const half = b.label.length * 3.6
      const center = LEFT + slot * (i + 0.5)
      if (!b.label || center - half < free || center + half > width) return ''
      free = center + half + 6
      return b.label
    })
  })
  const text = $derived.by(() => {
    if (picked === null || !buckets[picked]) return tr('Kilometer', 'Kilometres')
    const { name, summary } = buckets[picked]
    if (summary.pace === null) return tr(`${name}: kein Lauf`, `${name}: no run`)
    return tr(`${name}: ${km(summary.distanceM)} km · ${pace(summary.pace)} min/km${summary.runs === 1 ? '' : ` · ${summary.runs} Läufe`}`, `${name}: ${km(summary.distanceM)} km · ${pace(summary.pace)} min/km${summary.runs === 1 ? '' : ` · ${summary.runs} runs`}`)
  })

  function pick(event: PointerEvent) {
    const at = event.clientX - (event.currentTarget as Element).getBoundingClientRect().left - LEFT
    picked = Math.max(0, Math.min(buckets.length - 1, Math.floor(at / slot)))
  }
  function move(event: KeyboardEvent) {
    const by = { ArrowLeft: -1, ArrowRight: 1 }[event.key]
    if (!by) return
    event.preventDefault()
    picked = Math.max(0, Math.min(buckets.length - 1, (picked ?? (by > 0 ? -1 : buckets.length)) + by))
  }
</script>

<p class="soft" aria-live="polite">{text}</p>
<!-- svelte-ignore a11y_no_noninteractive_tabindex, a11y_no_noninteractive_element_interactions -->
<div
  role="application" aria-label={tr('Diagramm Distanz. Mit den Pfeiltasten Werte ablesen.', 'Distance chart. Use the arrow keys to read values.')} tabindex="0" bind:clientWidth={width}
  onpointermove={(e) => e.pointerType === 'mouse' && pick(e)} onpointerdown={pick} onpointerleave={(e) => e.pointerType === 'mouse' && (picked = null)} onkeydown={move}
>
  <svg {width} height={HEIGHT} aria-hidden="true">
    {#each ticks as tick (tick)}
      <line x1={LEFT} x2={width} y1={y(tick)} y2={y(tick)} />
      <text x={LEFT - 8} y={y(tick) + 4} text-anchor="end">{tick}</text>
    {/each}
    {#each buckets as bucket, i (i)}
      {#if bucket.summary.distanceM > 0}<path class={{ dim: picked !== null && picked !== i }} d={shape(bucket, i)} />{/if}
      <text x={LEFT + slot * (i + 0.5)} y={HEIGHT - 4} text-anchor="middle">{labels[i]}</text>
    {/each}
  </svg>
</div>

<style>
  svg { display: block; }
  line { stroke: var(--line); }
  path { fill: var(--accent); }
  .dim { opacity: 0.4; }
  text { fill: var(--soft); font-size: 12px; font-variant-numeric: tabular-nums; }
</style>
