<script lang="ts">
  import type { MapSource, RunRow } from './api'
  import { dateTime, duration, km, pace } from './format'
  import { follow } from './router.svelte'
  import Heart from './Heart.svelte'
  import RoutePreview from './RoutePreview.svelte'
  import WeatherIcon from './WeatherIcon.svelte'

  let { runs, timezone, source, href }: { runs: RunRow[]; timezone: string; /** Noch nicht geladen: undefined, ohne Karte: null. */ source: MapSource | null | undefined; href: (run: RunRow) => string } = $props()
</script>

<ul>
  {#each runs as run (run.id)}
    <li>
      <a href={href(run)} onclick={follow} class={run.route ? 'mapped' : undefined}>
        {#if run.route}<span class="preview">{#if source !== undefined}<RoutePreview route={run.route} {source} />{/if}</span>{/if}
        <span class="name"><b>{run.name}</b> <span class="soft info">
          {dateTime(run.id, timezone)}{run.symbol ? ` · ${run.symbol}` : ''}
          {#if run.likes}<span class="weather" role="img" aria-label={run.likes === 1 ? '1 Like' : `${run.likes} Likes`}><Heart size={15} /> {run.likes}</span>{/if}
          {#if run.weather}<span class="weather"><WeatherIcon weather={run.weather} size={20} /> {Math.round(run.weather.temperature)} °C</span>{/if}
        </span></span>
        <span class="distance">{km(run.distanceM)} km</span>
        <span class="soft time">{duration(run.durationMs)}</span>
        <span class="soft pace">{pace(run.pace)} min/km</span>
      </a>
    </li>
  {/each}
</ul>

<style>
  ul { overflow: hidden; border-radius: 20px; background: var(--panel); }
  li + li { border-top: 1px solid var(--line); }
  li a { display: grid; grid-template-columns: 1fr auto; gap: 2px 16px; align-items: center; padding: 14px 20px; color: inherit; text-decoration: none; font-variant-numeric: tabular-nums; }
  li a:hover { background: var(--field); }
  li a:focus-visible { outline-offset: -3px; }
  .preview { grid-column: 1 / -1; display: grid; height: 170px; margin-bottom: 8px; }
  .name { display: grid; grid-row: span 2; }
  .info { display: flex; flex-wrap: wrap; align-items: center; gap: 0 12px; }
  .weather { display: inline-flex; align-items: center; gap: 5px; }
  .distance { font-size: 22px; font-weight: 600; text-align: right; }
  .time { display: none; }
  .pace { text-align: right; }
  @media (min-width: 720px) {
    li a { grid-template-columns: 1fr 7em 5em 7em; }
    li a.mapped { grid-template-columns: 240px 1fr 7em 5em 7em; }
    .preview { grid-column: auto; height: 130px; margin: 0; }
    .name { grid-row: auto; }
    .time { display: block; text-align: right; }
  }
</style>
