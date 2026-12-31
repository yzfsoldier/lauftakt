<script lang="ts">
  import { onMount } from 'svelte'
  import { api, type ReportState } from './api'
  import type { Load } from './session'

  let { id, load }: { id: string; load: Load } = $props()
  const POLL_MS = 4000
  let status = $state.raw<ReportState>()
  const report = $derived(status?.report)
  let error = $state('')
  let busy = $state(false)
  let timer: ReturnType<typeof setTimeout> | undefined
  let gone = false

  const fetchState = () =>
    load(async () => {
      status = await api<ReportState>('GET', `/runs/${id}/report`)
      error = ''
    }, (text) => (error = text)).then(() => {
      clearTimeout(timer)
      if (status?.working && !gone) timer = setTimeout(fetchState, POLL_MS)
    })

  onMount(() => {
    void fetchState()
    return () => {
      gone = true
      clearTimeout(timer)
    }
  })

  async function create() {
    busy = true
    error = ''
    let failed = ''
    await load(() => api('POST', `/runs/${id}/report`), (text) => (failed = text))
    if (failed) error = failed
    else await fetchState()
    busy = false
  }

  /** Zerlegt den Text an **fetten** Stellen; einzelne übrige Sternchen verschwinden. */
  const parts = (text: string) => text.split(/\*\*(.+?)\*\*/).map((part, i) => ({ bold: i % 2 === 1, text: part.replaceAll('**', '') }))
</script>

{#snippet rich(text: string)}{#each parts(text) as part, i (i)}{#if part.bold}<b>{part.text}</b>{:else}{part.text}{/if}{/each}{/snippet}

{#if error || (status && (status.available || report))}
  <section class="panel">
    <h2>KI-Bericht</h2>
    {#if report}
      {#if report.summary}<p class="summary">{report.summary}</p>{/if}
      {#each report.points as point, i (i)}
        <div>
          {#if point.title}<h3>{point.title}</h3>{/if}
          <p>{@render rich(point.text)}</p>
        </div>
      {/each}
      {#if report.suggestions.length}
        <div class="next">
          <h3>Für den nächsten Lauf</h3>
          <ol>{#each report.suggestions as s, i (i)}<li>{@render rich(s.text)}<p class="soft">{@render rich(s.reason)}</p></li>{/each}</ol>
        </div>
      {/if}
      {#if report.unknownNumbers.length}<p class="soft">Nicht in deinen Messwerten gefunden: {report.unknownNumbers.join(' · ')}</p>{/if}
      <p class="soft">Von einer KI geschrieben ({report.model}). Kann Fehler enthalten.</p>
    {/if}
    {#if status?.working}
      <p role="status">Der Bericht wird erstellt. Das dauert meist ein bis drei Minuten. Du kannst die Seite solange verlassen.</p>
    {:else}
      {#if error || status?.error}<p class="error" role="alert">{error || status?.error}</p>{/if}
      {#if status?.available}
        {#if !report}
          <p class="soft">
            Wertet den Lauf aus und vergleicht ihn mit dem vorherigen. Das Sprachmodell erhält dein Ziel, Kennzahlen, Wetter, Bewertung und Notizen,
            aber keine GPS-Positionen.
          </p>
        {/if}
        <button class="start" onclick={create} disabled={busy}>{report ? 'Neu erstellen' : 'Bericht erstellen'}</button>
      {/if}
    {/if}
  </section>
{/if}

<style>
  h3 { margin: 0; font-size: 15px; color: var(--accent); }
  .summary { font-size: 20px; line-height: 1.35; font-weight: 500; }
  .next { padding: 16px; border-radius: 14px; background: var(--field); }
  .next h3 { color: inherit; }
  ol { display: grid; gap: 12px; margin: 12px 0 0; padding-left: 20px; }
  .start { justify-self: start; }
</style>
