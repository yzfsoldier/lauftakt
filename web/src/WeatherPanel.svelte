<script lang="ts">
  import { tr } from './lang'
  import type { Weather } from './api'
  import { decimal } from './format'
  import WeatherIcon from './WeatherIcon.svelte'

  let { weather }: { weather: Weather } = $props()
  const percent = (part: number) => tr(`etwa ${Math.round(part * 100)} % der Strecke`, `about ${Math.round(part * 100)} % of the route`)
</script>

<section class="panel">
  <h2>{tr('Wetter', 'Weather')}</h2>
  <p class="now"><WeatherIcon weather={weather.badge} size={34} /> <b>{Math.round(weather.badge.temperature)} °C</b> <span>{weather.badge.description}</span></p>
  <dl>
    <div><dt>{tr('Gefühlt', 'Feels like')}</dt><dd>{Math.round(weather.apparent)} °C</dd></div>
    <div><dt>{tr('Wind (Böen)', 'Wind (gusts)')}</dt><dd>{Math.round(weather.wind)} ({Math.round(weather.gusts)}) km/h</dd></div>
    {#if weather.windOrigin}<div><dt>{tr('Windrichtung', 'Wind direction')}</dt><dd>{tr(`aus ${weather.windOrigin}`, `from the ${weather.windOrigin}`)}</dd></div>{/if}
    {#if weather.against !== null}<div><dt>{tr('Gegenwind', 'Headwind')}</dt><dd>{percent(weather.against)}</dd></div>{/if}
    {#if weather.behind !== null}<div><dt>{tr('Rückenwind', 'Tailwind')}</dt><dd>{percent(weather.behind)}</dd></div>{/if}
    <div><dt>{tr('Luftfeuchtigkeit', 'Humidity')}</dt><dd>{weather.humidity} %</dd></div>
    <div><dt>{tr('Niederschlag', 'Precipitation')}</dt><dd>{weather.precipitation > 0 ? `${decimal(weather.precipitation, 1)} mm/h` : tr('keiner', 'none')}</dd></div>
  </dl>
  <p class="soft">{tr('Wetterdaten von', 'Weather data from')} <a href="https://open-meteo.com/" target="_blank" rel="noreferrer">Open-Meteo.com</a> (CC BY 4.0)</p>
</section>

<style>
  .now { display: flex; align-items: center; gap: 12px; }
  b { font-size: 28px; font-weight: 600; }
</style>
