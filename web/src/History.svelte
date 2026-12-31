<script lang="ts">
  import { onMount } from 'svelte'
  import { api, type ImportResult, type RunRow } from './api'
  import { filter, LENGTHS, resetFilter, select, year } from './filter.svelte'
  import { dateTime, duration, km, month, pace } from './format'
  import { follow } from './router.svelte'
  import type { Load } from './session'
  import WeatherIcon from './WeatherIcon.svelte'

  let { timezone, load }: { timezone: string; load: Load } = $props()
  /** Kürzere Aufzeichnungen sind meist Tests, wie in der App. */
  const MIN_DISTANCE_M = 200
  let runs = $state.raw<RunRow[]>()
  let error = $state('')
  let showShort = $state(false)
  let progress = $state('')
  let result = $state('')
  let dragging = $state(false)
  let input = $state<HTMLInputElement>()

  const normal = $derived((runs ?? []).filter((r) => showShort || r.distanceM >= MIN_DISTANCE_M))
  const filtered = $derived(!!(filter.text.trim() || filter.year || filter.length))
  const shown = $derived(filtered ? select(normal, timezone) : normal)
  const years = $derived([...new Set([...normal.map((r) => year(r.id, timezone)), ...(filter.year ? [filter.year] : [])])].sort().reverse())
  const short = $derived((runs ?? []).filter((r) => r.distanceM < MIN_DISTANCE_M).length)
  const sum = (list: RunRow[]) => list.reduce((total, r) => total + r.distanceM, 0)
  const count = (n: number) => (n === 1 ? '1 Lauf' : `${n} Läufe`)
  const months = $derived([...Map.groupBy(shown, (r) => month(r.id, timezone))])

  const fetchRuns = async () => {
    runs = await api<RunRow[]>('GET', '/runs')
  }
  onMount(() => void load(fetchRuns, (text) => (error = text)))

  async function importFiles(files: File[]) {
    if (!files.length || progress) return
    error = result = ''
    const total: ImportResult = { added: 0, completed: 0, known: 0, unreadable: 0, otherSports: 0, ratings: 0, trashed: 0 }
    await load(async () => {
      for (const [i, file] of files.entries()) {
        progress = files.length > 1 ? `Datei ${i + 1} von ${files.length} wird importiert …` : 'Import läuft …'
        const one = await api<ImportResult>('POST', '/runs/import', file)
        for (const key of Object.keys(total) as (keyof ImportResult)[]) total[key] += one[key]
      }
    }, (text) => (error = text))
    progress = ''
    result = [
      `Importiert: ${count(total.added)}`, total.completed && `Ergänzt: ${count(total.completed)}`,
      total.ratings && (total.ratings === 1 ? '1 Bewertung' : `${total.ratings} Bewertungen`), total.known && `${total.known} schon vorhanden`,
      total.unreadable && `${total.unreadable} nicht lesbar`, total.otherSports && `${total.otherSports} kein Lauf`,
      total.trashed && `${total.trashed} im Papierkorb`,
    ].filter(Boolean).join(', ')
    await load(fetchRuns, (text) => (error = text))
  }

  function drop(event: DragEvent) {
    event.preventDefault()
    dragging = false
    importFiles([...(event.dataTransfer?.files ?? [])])
  }
</script>

<svelte:window ondragover={(e) => { e.preventDefault(); dragging = true }} ondragleave={(e) => { if (!e.relatedTarget) dragging = false }} ondrop={drop} />

<main>
  <div class="head">
    <div>
      <h1>Verlauf</h1>
      {#if normal.length}<p class="soft" role="status">{count(shown.length)}{filtered ? ` von ${normal.length}` : ''}, zusammen {km(sum(shown))} km</p>{/if}
    </div>
    <div class="actions">
      <button onclick={() => input?.click()} disabled={!!progress}>Läufe importieren</button>
      {#if runs?.length}<a class="button" href="/api/runs/export" download>Alle exportieren</a>{/if}
    </div>
    <input
      bind:this={input} type="file" multiple accept=".zip,.csv,.fit" hidden
      onchange={(e) => { importFiles([...(e.currentTarget.files ?? [])]); e.currentTarget.value = '' }}
    />
  </div>
  {#if dragging}<p class="drop">Dateien hier loslassen</p>{/if}
  {#if progress}<p role="status">{progress}</p>{/if}
  {#if result}<p class="done" role="status">{result}</p>{/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}

  {#if !runs}
    {#if !error}<p class="soft">Läufe werden geladen …</p>{/if}
  {:else if !normal.length}
    <section class="panel">
      <h2>Noch keine Läufe</h2>
      <p class="soft">
        In der App unter „Einstellungen“ → „Datensicherung“ auf „Sichern“ tippen und die ZIP-Datei hier importieren. Einzelne CSV-Dateien und
        FIT-Dateien von Garmin gehen auch.
      </p>
    </section>
  {:else}
    <div class="filter" role="search">
      <label>Suche <input bind:value={filter.text} type="search" placeholder="Ort, Monat, Wetter, Notiz" autocomplete="off" /></label>
      <label>
        Jahr
        <select bind:value={filter.year}>
          <option value="">Alle</option>
          {#each years as y (y)}<option value={y}>{y}</option>{/each}
        </select>
      </label>
      <label>
        Länge
        <select bind:value={filter.length}>
          <option value="">Alle</option>
          {#each LENGTHS as l (l.key)}<option value={l.key}>{l.label}</option>{/each}
        </select>
      </label>
      {#if filtered}<button onclick={resetFilter}>Zurücksetzen</button>{/if}
    </div>
    {#if !shown.length}<section class="panel"><p>Kein Lauf passt zu dieser Auswahl.</p></section>{/if}
  {/if}
  {#each months as [name, list] (name)}
    <section>
      <h2><span>{name}</span> <span class="soft">{count(list.length)} · {km(sum(list))} km</span></h2>
      <ul>
        {#each list as run (run.id)}
          <li>
            <a href="/laeufe/{run.id}" onclick={follow}>
              <span class="name"><b>{run.name}</b> <span class="soft info">
                {dateTime(run.id, timezone)}{run.symbol ? ` · ${run.symbol}` : ''}
                {#if run.weather}<span class="weather"><WeatherIcon weather={run.weather} size={20} /> {Math.round(run.weather.temperature)} °C</span>{/if}
              </span></span>
              <span class="distance">{km(run.distanceM)} km</span>
              <span class="soft time">{duration(run.durationMs)}</span>
              <span class="soft pace">{pace(run.pace)} min/km</span>
            </a>
          </li>
        {/each}
      </ul>
    </section>
  {/each}
  {#if short}
    <p class="head soft">
      <span>{short === 1 ? '1 Aufzeichnung' : `${short} Aufzeichnungen`} unter {MIN_DISTANCE_M} m{showShort ? '' : ' ausgeblendet'}</span>
      <button onclick={() => (showShort = !showShort)}>{showShort ? 'Ausblenden' : 'Anzeigen'}</button>
    </p>
  {/if}
  {#if shown.some((r) => r.name.includes(' in '))}
    <p class="soft">Ortsnamen: © <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">OpenStreetMap-Mitwirkende</a></p>
  {/if}
  {#if runs}<a class="trash" href="/papierkorb" onclick={follow}>Papierkorb</a>{/if}
</main>

<style>
  .head { display: flex; justify-content: space-between; align-items: center; gap: 16px; }
  .actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
  .filter { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; align-items: end; }
  .filter label:first-child, .filter button { grid-column: 1 / -1; }
  .trash { justify-self: start; padding: 10px 4px; }
  .drop { padding: 32px; border: 2px dashed var(--accent); border-radius: 20px; text-align: center; font-weight: 600; }
  section { display: grid; gap: 12px; }
  section > h2 { display: flex; justify-content: space-between; align-items: baseline; gap: 12px; padding: 0 4px; }
  h2 .soft { font-weight: 400; font-variant-numeric: tabular-nums; }
  ul { overflow: hidden; border-radius: 20px; background: var(--panel); }
  li + li { border-top: 1px solid var(--line); }
  li a { display: grid; grid-template-columns: 1fr auto; gap: 2px 16px; align-items: center; padding: 14px 20px; color: inherit; text-decoration: none; font-variant-numeric: tabular-nums; }
  li a:hover { background: var(--field); }
  li a:focus-visible { outline-offset: -3px; }
  .name { display: grid; grid-row: span 2; }
  .info { display: flex; flex-wrap: wrap; align-items: center; gap: 0 12px; }
  .weather { display: inline-flex; align-items: center; gap: 5px; }
  .distance { font-size: 22px; font-weight: 600; text-align: right; }
  .time { display: none; }
  .pace { text-align: right; }
  @media (min-width: 720px) {
    li a { grid-template-columns: 1fr 7em 5em 7em; }
    .name { grid-row: auto; }
    .filter { grid-template-columns: 1fr 9em 12em; }
    .filter:has(button) { grid-template-columns: 1fr 9em 12em auto; }
    .filter label:first-child, .filter button { grid-column: auto; }
    .time { display: block; text-align: right; }
  }
</style>
