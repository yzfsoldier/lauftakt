<script lang="ts">
  import { api, type Rating } from './api'
  import type { Load } from './session'

  let { id, rating, load, onsaved }: { id: string; rating: Rating | null; load: Load; onsaved: () => Promise<void> } = $props()
  const feelings = [['😫', 'Sehr schlecht'], ['🙁', 'Schlecht'], ['😐', 'Okay'], ['🙂', 'Gut'], ['😄', 'Sehr gut']] as const
  /** Wie RunRating.effortLabel in der App. */
  const efforts = ['sehr leicht', 'sehr leicht', 'leicht', 'leicht', 'mittel', 'mittel', 'anstrengend', 'anstrengend', 'sehr anstrengend', 'maximal']
  let editing = $state(false)
  let busy = $state(false)
  let error = $state('')
  /** 0 steht für „keine Angabe“. */
  let effort = $state(0)
  let feeling = $state(0)
  let note = $state('')

  function edit() {
    effort = rating?.effort ?? 0
    feeling = rating?.level ?? 0
    note = rating?.note ?? ''
    error = ''
    editing = true
  }

  async function save(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    await load(async () => {
      await api('POST', `/runs/${id}/rating`, { effort: effort || null, feeling: feeling || null, note })
      await onsaved()
      editing = false
    }, (text) => (error = text))
    busy = false
  }
</script>

<section class="panel">
  <h2>Deine Bewertung</h2>
  {#if editing}
    <form onsubmit={save}>
      <label>
        <span class="row">Anstrengung <span class="soft">{effort ? `${effort} von 10, ${efforts[effort - 1]}` : 'keine Angabe'}</span></span>
        <input type="range" min="0" max="10" bind:value={effort} />
      </label>
      <div>
        <p class="row">Gefühl <span class="soft">{feeling ? feelings[feeling - 1][1] : 'keine Angabe'}</span></p>
        <div class="faces" role="group" aria-label="Gefühl">
          <!-- Nochmaliges Klicken nimmt die Auswahl zurück. -->
          {#each feelings as [symbol, name], i (name)}
            <button type="button" class="face" aria-pressed={feeling === i + 1} aria-label={name} title={name} onclick={() => (feeling = feeling === i + 1 ? 0 : i + 1)}>{symbol}</button>
          {/each}
        </div>
      </div>
      <label>Notizen <textarea bind:value={note} rows="4" maxlength="1000"></textarea></label>
      {#if error}<p class="error" role="alert">{error}</p>{/if}
      <div class="actions">
        <button class="main" disabled={busy}>Speichern</button>
        <button type="button" onclick={() => (editing = false)} disabled={busy}>Abbrechen</button>
      </div>
    </form>
  {:else}
    {#if rating}
      <dl>
        {#if rating.effort !== null}<div><dt>Anstrengung</dt><dd>{rating.effort} von 10, {rating.effortLabel}</dd></div>{/if}
        {#if rating.feeling !== null}<div><dt>Gefühl</dt><dd>{rating.symbol} {rating.feeling}</dd></div>{/if}
      </dl>
      {#if rating.note}<p class="note">{rating.note}</p>{/if}
    {:else}
      <p class="soft">Wie anstrengend war der Lauf, und wie hast du dich gefühlt?</p>
    {/if}
    <button class="start" onclick={edit}>{rating ? 'Bearbeiten' : 'Lauf bewerten'}</button>
  {/if}
</section>

<style>
  .row { display: flex; justify-content: space-between; gap: 16px; font-size: 15px; font-weight: 500; }
  .row .soft { font-weight: 400; }
  input[type='range'] { padding: 0; accent-color: var(--accent); background: none; }
  .faces { display: grid; grid-template-columns: repeat(5, 1fr); gap: 6px; margin-top: 6px; }
  .face { min-height: 52px; padding: 0; border-radius: 14px; font-size: 26px; }
  .actions { display: flex; gap: 8px; }
  .start { justify-self: start; }
  .note { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
