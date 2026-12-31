<script lang="ts">
  import type { Weather } from './api'
  import { decimal } from './format'
  import WeatherIcon from './WeatherIcon.svelte'

  let { weather }: { weather: Weather } = $props()
  const percent = (part: number) => `etwa ${Math.round(part * 100)} % der Strecke`
</script>

<section class="panel">
  <h2>Wetter</h2>
  <p class="now"><WeatherIcon weather={weather.badge} size={34} /> <b>{Math.round(weather.badge.temperature)} °C</b> <span>{weather.badge.description}</span></p>
  <dl>
    <div><dt>Gefühlt</dt><dd>{Math.round(weather.apparent)} °C</dd></div>
    <div><dt>Wind (Böen)</dt><dd>{Math.round(weather.wind)} ({Math.round(weather.gusts)}) km/h</dd></div>
    {#if weather.windOrigin}<div><dt>Windrichtung</dt><dd>aus {weather.windOrigin}</dd></div>{/if}
    {#if weather.against !== null}<div><dt>Gegenwind</dt><dd>{percent(weather.against)}</dd></div>{/if}
    {#if weather.behind !== null}<div><dt>Rückenwind</dt><dd>{percent(weather.behind)}</dd></div>{/if}
    <div><dt>Luftfeuchtigkeit</dt><dd>{weather.humidity} %</dd></div>
    <div><dt>Niederschlag</dt><dd>{weather.precipitation > 0 ? `${decimal(weather.precipitation, 1)} mm/h` : 'keiner'}</dd></div>
  </dl>
  <p class="soft">Wetterdaten von <a href="https://open-meteo.com/" target="_blank" rel="noreferrer">Open-Meteo.com</a> (CC BY 4.0)</p>
</section>

<style>
  .now { display: flex; align-items: center; gap: 12px; }
  b { font-size: 28px; font-weight: 600; }
</style>
