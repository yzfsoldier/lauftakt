<script lang="ts">
  import { api, type Calendar } from './api'
  import { dateTime, km } from './format'
  import { tr } from './lang'
  import { follow } from './router.svelte'
  import type { Load } from './session'

  let { timezone, load }: { timezone: string; load: Load } = $props()
  let offset = $state(0)
  let month = $state.raw<Calendar>()
  /** Tag des Monats, 0 ohne Auswahl. */
  let chosen = $state(0)
  let error = $state('')
  const runs = $derived(month?.days[chosen - 1]?.runs ?? [])

  $effect(() => {
    const query = `/calendar?offset=${offset}`
    let current = true
    load(async () => {
      const found = await api<Calendar>('GET', query)
      // Eine langsamere frühere Antwort darf die neuere nicht überschreiben.
      if (current) [month, chosen, error] = [found, 0, '']
    }, (text) => current && (error = text))
    return () => (current = false)
  })
</script>

<div class="calendar">
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if month}
    <div class="head">
      <button onclick={() => offset--} disabled={!month.hasEarlier} aria-label={tr('Früherer Monat', 'Earlier month')}>←</button>
      <h2 aria-live="polite">{month.title}</h2>
      <button onclick={() => offset++} disabled={offset === 0} aria-label={tr('Späterer Monat', 'Later month')}>→</button>
    </div>
    <div class="days">
      {#each month.weekdays as weekday (weekday)}<span class="weekday" aria-hidden="true">{weekday}</span>{/each}
      {#each { length: month.blanks }, i (i)}<span></span>{/each}
      {#each month.days as { day, name, today, runs } (day)}
        {#if runs.length}
          <button class={['day', { today }]} aria-pressed={chosen === day} aria-label={name} title={name} onclick={() => (chosen = chosen === day ? 0 : day)}><span>{day}</span></button>
        {:else}<span class={['day', { today }]}><span>{day}</span></span>{/if}
      {/each}
    </div>
    <p class="soft">{month.summary}</p>
    {#if runs.length}
      <ul>
        {#each runs as run (run.id)}
          <li><a href="/runs/{run.id}" onclick={follow}><span><span>{run.name}</span> <span class="soft">{dateTime(run.id, timezone)}</span></span> <b>{km(run.distanceM)} km</b></a></li>
        {/each}
      </ul>
    {/if}
  {/if}
</div>

<style>
  .calendar { display: grid; gap: 12px; }
  .head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
  h2 { text-align: center; }
  .days { display: grid; grid-template-columns: repeat(7, 1fr); row-gap: 4px; justify-items: center; }
  .weekday { color: var(--soft); font-size: 13px; }
  .day { display: grid; place-items: center; width: 40px; max-width: 100%; height: 40px; min-height: 0; padding: 0; border: 2px solid transparent; border-radius: 20px; background: none; font-weight: 400; font-variant-numeric: tabular-nums; }
  .day span { display: grid; place-items: center; width: 32px; max-width: 100%; height: 32px; border-radius: 16px; }
  .today { border-color: var(--accent); }
  button.day span { background: var(--accent); color: var(--on-accent); font-weight: 600; }
  button.day[aria-pressed='true'] { background: none; border-color: var(--ink); }
  a { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 8px 0; color: inherit; text-decoration: none; }
  a > span { display: grid; }
  a:hover b { color: var(--accent); }
  b { flex: none; font-size: 20px; font-weight: 600; font-variant-numeric: tabular-nums; }
</style>
