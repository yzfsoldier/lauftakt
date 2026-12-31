<script lang="ts">
  import type { WeatherBadge } from './api'

  let { weather, size = 22 }: { weather: WeatherBadge; size?: number } = $props()
  const id = $props.id()
  const sky = $derived(weather.sky)
  const rain = $derived(sky === 'rain' || sky === 'heavy_rain' || sky === 'snow' || sky === 'thunder')
  const rays = [0, 45, 90, 135, 180, 225, 270, 315]
</script>

<!-- Dieselben Symbole wie WeatherIcon.kt in der App, gezeichnet auf einem Raster von 24 × 24. -->
{#snippet sun(x: number, y: number, r: number)}
  <circle class="sun" cx={x} cy={y} {r} />
  {#each rays as angle (angle)}<line class="ray" x1={x + r + 2} y1={y} x2={x + r + 4.2} y2={y} transform="rotate({angle} {x} {y})" />{/each}
{/snippet}
{#snippet moon(x: number, y: number, r: number)}
  <mask id="{id}-m"><rect width="24" height="24" fill="#fff" /><circle cx={x + r * 0.55} cy={y - r * 0.35} r={r * 0.85} fill="#000" /></mask>
  <circle class="moon" cx={x} cy={y} {r} mask="url(#{id}-m)" />
{/snippet}
{#snippet cloud(dx: number, dy: number)}
  <g class="cloud" transform="translate({dx} {dy})">
    <rect x="6" y="12" width="10.5" height="6" /><circle cx="6" cy="14.5" r="3.5" /><circle cx="11" cy="11" r="5" /><circle cx="16.5" cy="14" r="4" />
  </g>
{/snippet}
{#snippet drops(xs: number[], length: number)}
  {#each xs as x (x)}<line class="drop" x1={x + 0.8} y1="17.5" x2={x + 0.8 - length / 3} y2={17.5 + length} />{/each}
{/snippet}

{#if sky}
  <svg viewBox="0 0 24 24" width={size} height={size} role="img" aria-label={weather.description}>
    <title>{weather.description}</title>
    {#if sky === 'clear'}
      {#if weather.day}{@render sun(12, 12, 4.6)}{:else}{@render moon(12, 12, 8)}{/if}
    {:else if sky === 'partly'}
      {#if weather.day}{@render sun(8.5, 8.5, 3.4)}{:else}{@render moon(8, 8, 5.5)}{/if}
      {@render cloud(3, 3)}
    {:else if sky === 'fog'}
      <path class="fog" d="M4 6H18M2 10H20M5 14H22M3 18H17" />
    {:else}
      {@render cloud(0, rain ? -3.5 : 0)}
      {#if sky === 'rain'}{@render drops([9, 14.5], 3)}{:else if sky === 'heavy_rain'}{@render drops([7, 11.5, 16], 4.5)}{/if}
      {#if sky === 'snow'}<g class="flake"><circle cx="7.5" cy="18.5" r="1.4" /><circle cx="12" cy="21.5" r="1.4" /><circle cx="16.5" cy="18.5" r="1.4" /></g>{/if}
      {#if sky === 'thunder'}<path class="sun" d="M13 13.5 8.5 19H11.5L10 23.5 15.5 17H12.3L14.5 13.5Z" />{/if}
    {/if}
  </svg>
{/if}

<style>
  svg { flex: none; }
  .sun { fill: light-dark(#f0a000, #ffc24d); }
  .ray { stroke: light-dark(#f0a000, #ffc24d); stroke-width: 1.7; stroke-linecap: round; }
  .moon { fill: light-dark(#66789c, #c9d3e6); }
  .cloud { fill: light-dark(#8a939a, #aeb5ba); }
  .fog { stroke: light-dark(#8a939a, #aeb5ba); stroke-width: 2; stroke-linecap: round; }
  .drop { stroke: light-dark(#2478c2, #7fc4ff); stroke-width: 1.8; stroke-linecap: round; }
  .flake { fill: light-dark(#2478c2, #7fc4ff); }
</style>
