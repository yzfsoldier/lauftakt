<script lang="ts">
  import { onMount } from 'svelte'
  import { api, type MapSource, type Run, type SharedRun } from './api'
  import { ALTITUDE_STEPS, known, paceScale } from './chart'
  import { dateTime, decimal, duration, km, pace } from './format'
  import Metric from './Metric.svelte'
  import RatingPanel from './RatingPanel.svelte'
  import ReportPanel from './ReportPanel.svelte'
  import RouteMap from './RouteMap.svelte'
  import { follow, go } from './router.svelte'
  import RunChart from './RunChart.svelte'
  import RunShoePanel from './RunShoePanel.svelte'
  import SharePanel from './SharePanel.svelte'
  import type { Load } from './session'
  import WeatherPanel from './WeatherPanel.svelte'

  let { id, timezone, load, shared }: {
    id: string; timezone: string; load: Load; /** Schon geladen und ohne alles, was nur der Besitzer sehen und tun darf. */ shared?: SharedRun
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

  /** Nur Bewertung und Schuh, damit Karte und Diagramme stehen bleiben. */
  const reload = async () => {
    const { rating, shoe } = await api<Run>('GET', `/runs/${id}`)
    if (run) run = { ...run, rating, shoe }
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
          ['Höchster Puls', run.maxHeartRate, '/min'], ['Abstieg', run.descentM, ' m'], ['Kalorien', run.calories, ' kcal'],
          ['Leistung im Schnitt', run.powerW, ' W'],
          ['Training Effect (1–5)', run.trainingEffect === null ? null : decimal(run.trainingEffect, 1), ''],
          ['Erste Hälfte', pace(run.firstHalfPace), ' min/km'], ['Zweite Hälfte', pace(run.secondHalfPace), ' min/km'],
          ['Pausen', run.pauses ? `${run.pauses}, zusammen ${duration(run.pausedMs)}` : null, ''],
        ] as const).filter(([, value]) => value !== null)
      : [],
  )
  const forms = $derived(
    run
      ? [
          { key: 'contact', label: 'Kontakt', shown: run.contactMs !== null },
          { key: 'oscillation', label: 'Vertikal', shown: run.oscillationCm !== null },
          { key: 'step', label: 'Schritt', shown: run.stepM !== null },
        ].filter((f) => f.shown)
      : [],
  )
  const good = $derived(Math.round((run?.onTarget ?? 0) * 100))
  const fast = $derived(Math.round((run?.tooFast ?? 0) * 100))
  const chosen = $derived(forms.some((f) => f.key === form) ? form : forms[0]?.key)
</script>

<main>
  {#if !shared}<a class="back" href="/" onclick={follow}>← Verlauf</a>{/if}
  {#if error}
    <p class="error" role="alert">{error}</p>
  {:else if !run}
    <p class="soft">Lauf wird geladen …</p>
  {:else}
    <div>
      <h1>{run.name}</h1>
      <p class="soft">{dateTime(run.id, timezone)} Uhr</p>
    </div>
    {#if located}
      <section class="route">
        <RouteMap course={run.course} {source} bind:picked />
        {#if scale}
          <div class="legend soft">
            <span>{pace(scale.slow)} langsamer</span>
            <span>{scale.hasTarget ? 'Ziel' : 'Mitte'} {pace(scale.center)}</span>
            <span>{pace(scale.fast)} schneller</span>
          </div>
        {/if}
      </section>
    {/if}
    <div class="metrics">
      <Metric label="Distanz" value={km(run.distanceM)} unit="km" />
      <Metric label="Laufzeit" value={duration(run.durationMs)} />
      <Metric label="Tempo" value={pace(run.pace)} unit="min/km" />
      <Metric label="Schritte" value={run.cadence} unit="/min" />
      {#if run.heartRate !== null || run.ascentM !== null}
        <Metric label="Puls im Schnitt" value={run.heartRate} unit="/min" />
        <Metric label="Anstieg" value={run.ascentM} unit="m" />
      {/if}
    </div>
    <div class="columns">
      <div class="stack">
        <section class="panel">
          <h2>Tempoverlauf</h2>
          <RunChart
            name="Tempo" course={run.course} values={run.course.pace} steps={[15, 30, 60, 120, 300]} unit="min/km" lowOnTop tolerance={run.tolerance}
            hint={run.targetPace === null ? 'min/km' : 'min/km, grün: Zielbereich ±3 %'} missing="Stand" format={(v) => pace(Math.round(v))} average={run.pace} bind:picked
          />
        </section>
        {#if run.heartRate !== null}
          <section class="panel">
            <h2>Pulsverlauf</h2>
            <RunChart name="Puls" course={run.course} values={run.course.heartRate} steps={[5, 10, 20, 50]} unit="Schläge/min" hint="Schläge/min" format={whole} average={run.heartRate} bind:picked />
          </section>
        {/if}
        {#if chosen}
          <section class="panel">
            <h2>Laufwerte</h2>
            <dl>
              {#if run.contactMs !== null}<div><dt>Bodenkontaktzeit</dt><dd>{run.contactMs} ms</dd></div>{/if}
              {#if run.oscillationCm !== null}<div><dt>Vertikale Bewegung</dt><dd>{decimal(run.oscillationCm, 1)} cm</dd></div>{/if}
              {#if run.stepM !== null}<div><dt>Schrittlänge</dt><dd>{decimal(run.stepM, 2)} m</dd></div>{/if}
            </dl>
            {#if forms.length > 1}
              <div class="choice" role="group" aria-label="Diagramm">
                {#each forms as f (f.key)}<button aria-pressed={f.key === chosen} onclick={() => (form = f.key)}>{f.label}</button>{/each}
              </div>
            {/if}
            {#if chosen === 'contact'}
              <RunChart name="Bodenkontaktzeit" course={run.course} values={run.course.contactMs} steps={[5, 10, 20, 50]} unit="ms" hint="Millisekunden je Schritt" format={whole} average={run.contactMs} bind:picked />
            {:else if chosen === 'oscillation'}
              <RunChart name="Vertikale Bewegung" course={run.course} values={run.course.oscillationCm} steps={[0.5, 1, 2, 5]} unit="cm" hint="Auf und Ab in cm" format={(v) => decimal(v, 1)} average={run.oscillationCm} bind:picked />
            {:else}
              <RunChart name="Schrittlänge" course={run.course} values={run.course.stepM?.map((v) => (v === null ? null : v * 100))} steps={[5, 10, 20, 50]} unit="m" hint="Meter je Schritt" format={(v) => decimal(v / 100, 2)} average={run.stepM === null ? null : run.stepM * 100} bind:picked />
            {/if}
          </section>
        {/if}
        {#if heights.length > 1}
          <section class="panel">
            <h2>Höhenprofil</h2>
            <RunChart name="Höhe" course={run.course} values={run.course.altitudeM} steps={ALTITUDE_STEPS} unit="m" hint="Meter über dem Meer" format={whole} average={heights.reduce((a, b) => a + b, 0) / heights.length} relief={false} bind:picked />
          </section>
        {/if}
      </div>
      <div class="stack">
        {#if !shared}
          <RatingPanel {id} rating={run.rating} {load} onsaved={reload} />
          <ReportPanel {id} {load} />
          <RunShoePanel {id} shoe={run.shoe} {load} onsaved={reload} />
        {/if}
        {#if run.weather}<WeatherPanel weather={run.weather} />{/if}
        {#if run.onTarget !== null && run.tooFast !== null && run.targetPace !== null}
          <section class="panel">
            <h2>Zieltempo {pace(run.targetPace)} min/km</h2>
            <dl>
              <div><dt>Tempo passt (±3 %)</dt><dd>{good} %</dd></div>
              <div><dt>Zu schnell</dt><dd>{fast} %</dd></div>
              <div><dt>Zu langsam</dt><dd>{Math.max(0, 100 - good - fast)} %</dd></div>
            </dl>
          </section>
        {/if}
        {#if run.splits.length}
          <section class="panel">
            <h2>Kilometer</h2>
            <dl>{#each run.splits as split (split.label)}<div><dt>{split.label}</dt><dd>{pace(split.pace)} min/km</dd></div>{/each}</dl>
          </section>
        {/if}
        <section class="panel">
          <h2>Weitere Werte</h2>
          <dl>{#each more as [label, value, unit] (label)}<div><dt>{label}</dt><dd>{value}{unit}</dd></div>{/each}</dl>
        </section>
      </div>
    </div>
    {#if !shared}
    <SharePanel {id} {located} {load} />
    <section class="panel remove">
      {#if asking}
        <p>Der Lauf verschwindet auch auf dem Handy. Im Papierkorb lässt er sich 30 Tage lang wiederherstellen.</p>
        {#if removeError}<p class="error" role="alert">{removeError}</p>{/if}
        <div>
          <button class="main" onclick={remove} disabled={busy}>In den Papierkorb</button>
          <button onclick={() => (asking = false)} disabled={busy}>Abbrechen</button>
        </div>
      {:else}
        <div>
          <a class="button" href="/api/runs/{id}/csv" download>Als CSV exportieren</a>
          <button onclick={() => (asking = true)}>Lauf löschen</button>
        </div>
      {/if}
    </section>
    {:else if run.name.includes(' in ')}
      <p class="soft">Ortsname: © <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">OpenStreetMap-Mitwirkende</a></p>
    {/if}
  {/if}
</main>

<style>
  .remove { justify-items: start; }
  .remove div { display: flex; flex-wrap: wrap; gap: 8px; }
  .back { justify-self: start; }
  .route { display: grid; gap: 12px; }
  .legend { display: flex; justify-content: space-between; gap: 8px; padding-top: 16px; background: linear-gradient(90deg, #1557c0, #12a06a, #d63a0f) top / 100% 8px no-repeat; }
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
