<script lang="ts">
  import { tr } from './lang'
  import { api, type RunningRecord, type Stats } from './api'
  import CalendarView from './CalendarView.svelte'
  import DistanceBars from './DistanceBars.svelte'
  import { day, duration, km, pace } from './format'
  import Metric from './Metric.svelte'
  import { recordName, recordValue } from './records'
  import { follow } from './router.svelte'
  import type { Load } from './session'
  import WeeklyChart from './WeeklyChart.svelte'

  let { timezone, load }: { timezone: string; load: Load } = $props()
  const PERIODS = { week: tr('Woche', 'Week'), month: tr('Monat', 'Month'), year: tr('Jahr', 'Year'), total: tr('Gesamt', 'Total') }
  let period = $state<keyof typeof PERIODS>('week')
  let offset = $state(0)
  let stats = $state.raw<Stats>()
  let error = $state('')
  const streak = $derived(stats?.streak)

  $effect(() => {
    const query = `/stats?period=${period}&offset=${offset}`
    let current = true
    load(async () => {
      const found = await api<Stats>('GET', query)
      // Eine langsamere frühere Antwort darf die neuere nicht überschreiben.
      if (current) [stats, error] = [found, '']
    }, (text) => current && (error = text))
    return () => (current = false)
  })
</script>

{#snippet row(record: RunningRecord)}
  <span><span>{recordName(record)}</span> <span class="soft">{record.runId === null ? tr('ab ', 'from ') : ''}{day(record.date)}</span></span>
  <b>{recordValue(record.kind, record.value)}</b>
{/snippet}

<main>
  <h1>{tr('Statistik', 'Statistics')}</h1>
  <!-- Hängt nicht vom gewählten Zeitraum ab und steht deshalb darüber. -->
  {#if streak && stats?.records.length}
    <section class="panel activity">
      <div class="streak">
        <p class="total"><b>{streak.weeks}</b> {streak.unit}</p>
        <div class="weeks" role="img" aria-label={tr(`In ${streak.recent.filter(Boolean).length} der letzten ${streak.recent.length} Wochen gelaufen`, `Ran in ${streak.recent.filter(Boolean).length} of the last ${streak.recent.length} weeks`)}>
          {#each streak.recent as ran, i (i)}<i class={{ ran, open: !ran && i === streak.recent.length - 1 }}></i>{/each}
        </div>
        <p class="soft">{streak.hint}</p>
        <p class="soft">{streak.record}</p>
      </div>
      <CalendarView {timezone} {load} />
    </section>
    <WeeklyChart {load} />
  {/if}
  <div class="periods" role="group" aria-label={tr('Zeitraum', 'Period')}>
    {#each Object.entries(PERIODS) as [key, label] (key)}
      <button aria-pressed={key === period} onclick={() => { period = key as keyof typeof PERIODS; offset = 0 }}>{label}</button>
    {/each}
  </div>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if stats && !stats.records.length}
    <section class="panel">
      <h2>{tr('Noch keine Läufe', 'No runs yet')}</h2>
      <p class="soft">{tr('Nach dem ersten Import findest du hier Statistiken und Rekorde.', 'After your first import you will find statistics and records here.')}</p>
    </section>
  {:else if stats}
    <div class="span">
      {#if period !== 'total'}<button onclick={() => offset--} disabled={!stats.hasEarlier} aria-label={tr('Früherer Zeitraum', 'Earlier period')}>←</button>{/if}
      <h2>{stats.title}</h2>
      {#if period !== 'total'}<button onclick={() => offset++} disabled={offset === 0} aria-label={tr('Späterer Zeitraum', 'Later period')}>→</button>{/if}
    </div>
    <div class="columns">
      <div class="stack">
        <section class="panel">
          <div>
            <p class="total"><b>{km(stats.summary.distanceM)}</b> <span class="soft">km</span></p>
            {#if stats.previousDistanceM !== null}<p class="soft">{stats.previous}: {km(stats.previousDistanceM)} km</p>{/if}
          </div>
          {#if stats.summary.runs}<DistanceBars buckets={stats.buckets} />{:else}<p class="soft">{tr('Keine Läufe in diesem Zeitraum', 'No runs in this period')}</p>{/if}
        </section>
        {#if stats.summary.runs}
          <div class="metrics">
            <Metric label={tr('Läufe', 'Runs')} value={stats.summary.runs} />
            <Metric label={tr('Laufzeit', 'Time')} value={duration(stats.summary.durationMs)} />
            {#if stats.summary.pace !== null}<Metric label={tr('Tempo', 'Pace')} value={pace(stats.summary.pace)} unit="min/km" />{/if}
            <Metric label={tr('Pro Lauf', 'Per run')} value={km(Math.floor(stats.summary.distanceM / stats.summary.runs))} unit="km" />
            {#if period === 'total'}<Metric label={tr('Pro Woche', 'Per week')} value={km(Math.floor(stats.summary.distanceM / stats.weeks))} unit="km" />{/if}
            {#if stats.summary.onTarget !== null}<Metric label={tr('Tempo passte', 'On pace')} value={Math.round(stats.summary.onTarget * 100)} unit="%" />{/if}
            {#if stats.summary.heartRate !== null}<Metric label={tr('Puls im Schnitt', 'Average heart rate')} value={stats.summary.heartRate} unit="/min" />{/if}
            {#if stats.summary.ascentM !== null}<Metric label={tr('Anstieg', 'Ascent')} value={stats.summary.ascentM} unit="m" />{/if}
          </div>
        {/if}
      </div>
      <section class="panel">
        <h2>{tr('Rekorde', 'Records')}</h2>
        <p class="soft">{tr('Aus allen Läufen. Bestzeiten zählen auch innerhalb längerer Läufe, Pausen eingerechnet.', 'From all runs. Best times also count within longer runs, breaks included.')}</p>
        <ul>
          {#each stats.records as record (record.kind + record.meters)}
            <li>
              {#if record.runId === null}<div>{@render row(record)}</div>
              {:else}<a href="/runs/{record.runId}" onclick={follow}>{@render row(record)}</a>{/if}
            </li>
          {/each}
        </ul>
      </section>
    </div>
  {/if}
</main>

<style>
  .activity { grid-template-columns: repeat(auto-fit, minmax(min(280px, 100%), 1fr)); gap: 24px 48px; align-items: start; }
  .streak { display: grid; gap: 4px; }
  .weeks { display: flex; gap: 6px; margin: 12px 0; }
  .weeks i { flex: 1; height: 12px; border-radius: 6px; background: var(--field); }
  .weeks .ran { background: var(--accent); }
  .weeks .open { background: none; border: 2px solid var(--accent); }
  .periods { display: flex; gap: 8px; flex-wrap: wrap; }
  .span { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
  .span h2 { flex: 1; text-align: center; }
  .columns, .stack { display: grid; gap: 16px; align-items: start; }
  .total b { font-size: 44px; line-height: 1.1; font-weight: 600; font-variant-numeric: tabular-nums; }
  .metrics { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 12px; }
  li > * { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 10px 0; color: inherit; text-decoration: none; }
  li a:hover b { color: var(--accent); }
  li + li { border-top: 1px solid var(--line); }
  li > * > span { display: grid; }
  li b { flex: none; font-size: 20px; font-weight: 600; font-variant-numeric: tabular-nums; }
  @media (min-width: 960px) {
    .columns { grid-template-columns: minmax(0, 2fr) minmax(300px, 1fr); }
  }
</style>
