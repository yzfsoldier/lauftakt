<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type Likes, type MapSource, type Run, type SharedRun } from './api'
  import { ALTITUDE_STEPS, known, paceScale } from './chart'
  import { dateTime, decimal, duration, km, pace } from './format'
  import Heart from './Heart.svelte'
  import LikeButton from './LikeButton.svelte'
  import Metric from './Metric.svelte'
  import NewRecordsPanel from './NewRecordsPanel.svelte'
  import PhotoPanel from './PhotoPanel.svelte'
  import RatingPanel from './RatingPanel.svelte'
  import ReportPanel from './ReportPanel.svelte'
  import RouteMap from './RouteMap.svelte'
  import { follow, go } from './router.svelte'
  import RunChart from './RunChart.svelte'
  import RunTitle from './RunTitle.svelte'
  import RunShoePanel from './RunShoePanel.svelte'
  import SharePanel from './SharePanel.svelte'
  import type { Load } from './session'
  import WeatherPanel from './WeatherPanel.svelte'

  let { id, timezone, load, shared, base, likes, back }: {
    id: string; timezone: string; load: Load; /** Schon geladen und ohne alles, was nur der Besitzer sehen und tun darf. */ shared?: SharedRun; /** Adresse des fremden Laufs, für seine Bilder und Likes. */ base?: string; likes?: Likes; /** Wohin es von einem fremden Lauf zurückgeht. */ back?: { href: string; label: string }
  } = $props()
  // svelte-ignore state_referenced_locally
  let run = $state.raw<Run | undefined>(shared?.run)
  // svelte-ignore state_referenced_locally
  let source = $state.raw<MapSource | null>(shared?.map ?? null)
  let error = $state('')
  let picked = $state<number | null>(null)
  let form = $state('contact')
  let asking = $state(false)
  let busy = $state(false)
  let removeError = $state('')

  async function remove() {
    busy = true
    removeError = ''
    await load(async () => {
      await api('DELETE', `/runs/${id}`)
      go('/')
    }, (text) => (removeError = text))
    busy = false
  }

  /** Nur Name, Bewertung und Schuh, damit Karte und Diagramme stehen bleiben. */
  const reload = async () => {
    const { name, rating, shoe } = await api<Run>('GET', `/runs/${id}`)
    if (run) run = { ...run, name, rating, shoe }
  }

  onMount(() => void (shared || load(async () => {
    const [found, map] = await Promise.all([api<Run>('GET', `/runs/${id}`), api<{ source: MapSource | null }>('GET', '/map')])
    source = map.source
    run = found
  }, (text) => (error = text))))

  const located = $derived(!!run && run.course.latitude.filter((v, i) => v !== null && run!.course.longitude[i] !== null).length > 1)
  const scale = $derived(run && located ? paceScale(run.course) : null)
  const heights = $derived(run ? known(run.course.altitudeM) : [])
  const whole = (value: number) => String(Math.round(value))
  const more = $derived(
    run
      ? ([
          [tr('Höchster Puls', 'Highest heart rate'), run.maxHeartRate, '/min'], [tr('Abstieg', 'Descent'), run.descentM, ' m'], [tr('Kalorien', 'Calories'), run.calories, ' kcal'],
          [tr('Leistung im Schnitt', 'Average power'), run.powerW, ' W'],
          [tr('Training Effect (1–5)', 'Training Effect (1–5)'), run.trainingEffect === null ? null : decimal(run.trainingEffect, 1), ''],
          [tr('Erste Hälfte', 'First half'), pace(run.firstHalfPace), ' min/km'], [tr('Zweite Hälfte', 'Second half'), pace(run.secondHalfPace), ' min/km'],
          [tr('Pausen', 'Breaks'), run.pauses ? tr(`${run.pauses}, zusammen ${duration(run.pausedMs)}`, `${run.pauses}, ${duration(run.pausedMs)} in total`) : null, ''],
        ] as const).filter(([, value]) => value !== null)
      : [],
  )
  const forms = $derived(
    run
      ? [
          { key: 'contact', label: tr('Kontakt', 'Contact'), shown: run.contactMs !== null },
          { key: 'oscillation', label: tr('Vertikal', 'Vertical'), shown: run.oscillationCm !== null },
          { key: 'step', label: tr('Schritt', 'Stride'), shown: run.stepM !== null },
        ].filter((f) => f.shown)
      : [],
  )
  const good = $derived(Math.round((run?.onTarget ?? 0) * 100))
  const fast = $derived(Math.round((run?.tooFast ?? 0) * 100))
  const chosen = $derived(forms.some((f) => f.key === form) ? form : forms[0]?.key)
</script>

<main>
  {#if back}<a class="back" href={back.href} onclick={follow}>{back.label}</a>
  {:else if !shared}<a class="back" href="/" onclick={follow}>{tr('← Verlauf', '← History')}</a>{/if}
  {#if error}
    <p class="error" role="alert">{error}</p>
  {:else if !run}
    <p class="soft">{tr('Lauf wird geladen …', 'Loading run …')}</p>
  {:else}
    <div>
      <RunTitle {id} name={run.name} automatic={run.automatic} {load} onsaved={reload} />
      <p class="soft">{tr(`${dateTime(run.id, timezone)} Uhr`, `${dateTime(run.id, timezone)}`)}</p>
    </div>
    {#if base && likes}<LikeButton {base} {likes} {load} />
    {:else if run.likedBy}<p class="liked"><Heart /> {run.likedBy}</p>{/if}
    {#if located}
      <section class="route">
        <RouteMap course={run.course} {source} bind:picked />
        {#if scale}
          <div class={['legend', 'soft', source?.dark && 'dark']}>
            <span>{tr(`${pace(scale.slow)} langsamer`, `${pace(scale.slow)} slower`)}</span>
            <span>{scale.hasTarget ? tr('Ziel', 'Target') : tr('Mitte', 'Middle')} {pace(scale.center)}</span>
            <span>{tr(`${pace(scale.fast)} schneller`, `${pace(scale.fast)} faster`)}</span>
          </div>
        {/if}
      </section>
    {/if}
    {#if run.records.length}<NewRecordsPanel records={run.records} />{/if}
    <div class="metrics">
      <Metric label={tr('Distanz', 'Distance')} value={km(run.distanceM)} unit="km" />
      <Metric label={tr('Laufzeit', 'Time')} value={duration(run.durationMs)} />
      <Metric label={tr('Tempo', 'Pace')} value={pace(run.pace)} unit="min/km" />
      <Metric label={tr('Schritte', 'Steps')} value={run.cadence} unit="/min" />
      {#if run.heartRate !== null || run.ascentM !== null}
        <Metric label={tr('Puls im Schnitt', 'Average heart rate')} value={run.heartRate} unit="/min" />
        <Metric label={tr('Anstieg', 'Ascent')} value={run.ascentM} unit="m" />
      {/if}
    </div>
    <div class="columns">
      <div class="stack">
        <section class="panel">
          <h2>{tr('Tempoverlauf', 'Pace over distance')}</h2>
          <RunChart
            name={tr('Tempo', 'Pace')} course={run.course} values={run.course.pace} steps={[15, 30, 60, 120, 300]} unit="min/km" lowOnTop tolerance={run.tolerance}
            hint={run.targetPace === null ? 'min/km' : tr('min/km, grün: Zielbereich ±3 %', 'min/km, green: target range ±3 %')} missing={tr('Stand', 'standing')} format={(v) => pace(Math.round(v))} average={run.pace} bind:picked
          />
        </section>
        {#if run.heartRate !== null}
          <section class="panel">
            <h2>{tr('Pulsverlauf', 'Heart rate over distance')}</h2>
            <RunChart name={tr('Puls', 'Heart rate')} course={run.course} values={run.course.heartRate} steps={[5, 10, 20, 50]} unit={tr('Schläge/min', 'bpm')} hint={tr('Schläge/min', 'Beats per minute')} format={whole} average={run.heartRate} bind:picked />
          </section>
        {/if}
        {#if chosen}
          <section class="panel">
            <h2>{tr('Laufwerte', 'Running form')}</h2>
            <dl>
              {#if run.contactMs !== null}<div><dt>{tr('Bodenkontaktzeit', 'Ground contact time')}</dt><dd>{run.contactMs} ms</dd></div>{/if}
              {#if run.oscillationCm !== null}<div><dt>{tr('Vertikale Bewegung', 'Vertical oscillation')}</dt><dd>{decimal(run.oscillationCm, 1)} cm</dd></div>{/if}
              {#if run.stepM !== null}<div><dt>{tr('Schrittlänge', 'Stride length')}</dt><dd>{decimal(run.stepM, 2)} m</dd></div>{/if}
            </dl>
            {#if forms.length > 1}
              <div class="choice" role="group" aria-label={tr('Diagramm', 'Chart')}>
                {#each forms as f (f.key)}<button aria-pressed={f.key === chosen} onclick={() => (form = f.key)}>{f.label}</button>{/each}
              </div>
            {/if}
            {#if chosen === 'contact'}
              <RunChart name={tr('Bodenkontaktzeit', 'Ground contact time')} course={run.course} values={run.course.contactMs} steps={[5, 10, 20, 50]} unit="ms" hint={tr('Millisekunden je Schritt', 'Milliseconds per step')} format={whole} average={run.contactMs} bind:picked />
            {:else if chosen === 'oscillation'}
              <RunChart name={tr('Vertikale Bewegung', 'Vertical oscillation')} course={run.course} values={run.course.oscillationCm} steps={[0.5, 1, 2, 5]} unit="cm" hint={tr('Auf und Ab in cm', 'Up and down in cm')} format={(v) => decimal(v, 1)} average={run.oscillationCm} bind:picked />
            {:else}
              <RunChart name={tr('Schrittlänge', 'Stride length')} course={run.course} values={run.course.stepM?.map((v) => (v === null ? null : v * 100))} steps={[5, 10, 20, 50]} unit="m" hint={tr('Meter je Schritt', 'Metres per step')} format={(v) => decimal(v / 100, 2)} average={run.stepM === null ? null : run.stepM * 100} bind:picked />
            {/if}
          </section>
        {/if}
        {#if heights.length > 1}
          <section class="panel">
            <h2>{tr('Höhenprofil', 'Elevation')}</h2>
            <RunChart name={tr('Höhe', 'Elevation')} course={run.course} values={run.course.altitudeM} steps={ALTITUDE_STEPS} unit="m" hint={tr('Meter über dem Meer', 'Metres above sea level')} format={whole} average={heights.reduce((a, b) => a + b, 0) / heights.length} relief={false} bind:picked />
          </section>
        {/if}
      </div>
      <div class="stack">
        {#if !shared || run.photos.length}<PhotoPanel {id} photos={run.photos} {load} {base} />{/if}
        {#if !shared}
          <RatingPanel {id} rating={run.rating} {load} onsaved={reload} />
          <ReportPanel {id} {load} />
          <RunShoePanel {id} shoe={run.shoe} {load} onsaved={reload} />
        {/if}
        {#if run.weather}<WeatherPanel weather={run.weather} />{/if}
        {#if run.onTarget !== null && run.tooFast !== null && run.targetPace !== null}
          <section class="panel">
            <h2>{tr(`Zieltempo ${pace(run.targetPace)} min/km`, `Target pace ${pace(run.targetPace)} min/km`)}</h2>
            <dl>
              <div><dt>{tr('Tempo passt (±3 %)', 'On pace (±3 %)')}</dt><dd>{good} %</dd></div>
              <div><dt>{tr('Zu schnell', 'Too fast')}</dt><dd>{fast} %</dd></div>
              <div><dt>{tr('Zu langsam', 'Too slow')}</dt><dd>{Math.max(0, 100 - good - fast)} %</dd></div>
            </dl>
          </section>
        {/if}
        {#if run.splits.length}
          <section class="panel">
            <h2>{tr('Kilometer', 'Kilometres')}</h2>
            <dl>{#each run.splits as split (split.label)}<div><dt>{split.label}</dt><dd>{pace(split.pace)} min/km</dd></div>{/each}</dl>
          </section>
        {/if}
        <section class="panel">
          <h2>{tr('Weitere Werte', 'More values')}</h2>
          <dl>{#each more as [label, value, unit] (label)}<div><dt>{label}</dt><dd>{value}{unit}</dd></div>{/each}</dl>
        </section>
      </div>
    </div>
    {#if !shared}
    <SharePanel {timezone} {id} {located} {load} />
    <section class="panel remove">
      {#if asking}
        <p>{tr('Der Lauf verschwindet auch auf dem Handy. Im Papierkorb lässt er sich 30 Tage lang wiederherstellen.', 'The run also disappears from your phone. You can restore it from the trash for 30 days.')}</p>
        {#if removeError}<p class="error" role="alert">{removeError}</p>{/if}
        <div>
          <button class="main" onclick={remove} disabled={busy}>{tr('In den Papierkorb', 'Move to trash')}</button>
          <button onclick={() => (asking = false)} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
        </div>
      {:else}
        <div>
          <a class="button" href="/api/runs/{id}/csv" download>{tr('Als CSV exportieren', 'Export as CSV')}</a>
          <button onclick={() => (asking = true)}>{tr('Lauf löschen', 'Delete run')}</button>
        </div>
      {/if}
    </section>
    {:else if run.name.includes(' in ')}
      <p class="soft">{tr('Ortsname: ©', 'Place name: ©')} <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">{tr('OpenStreetMap-Mitwirkende', 'OpenStreetMap contributors')}</a></p>
    {/if}
  {/if}
</main>

<style>
  .remove { justify-items: start; }
  .remove div { display: flex; flex-wrap: wrap; gap: 8px; }
  .back { justify-self: start; }
  .liked { display: flex; align-items: center; gap: 8px; overflow-wrap: anywhere; }
  .liked :global(svg) { color: var(--accent); }
  .route { display: grid; gap: 12px; }
  .legend { display: flex; justify-content: space-between; gap: 8px; padding-top: 16px; background: linear-gradient(90deg, #1557c0, #12a06a, #d63a0f) top / 100% 8px no-repeat; }
  .legend.dark { background-image: linear-gradient(90deg, #4c9bff, #4fd39a, #ff8a3d); }
  .legend span:nth-child(2) { text-align: center; }
  .legend span:last-child { text-align: right; }
  .metrics { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 12px; }
  .columns { display: grid; gap: 16px; align-items: start; }
  .stack { display: grid; gap: 16px; }
  .choice { display: flex; gap: 8px; flex-wrap: wrap; }
  @media (min-width: 960px) {
    .columns { grid-template-columns: minmax(0, 2fr) minmax(280px, 1fr); }
  }
</style>
