<script lang="ts">
  import { tr } from './lang'
  import { api, type Rating } from './api'
  import type { Load } from './session'

  let { id, rating, load, onsaved }: { id: string; rating: Rating | null; load: Load; onsaved: () => Promise<void> } = $props()
  const feelings = [['😫', tr('Sehr schlecht', 'Very bad')], ['🙁', tr('Schlecht', 'Bad')], ['😐', tr('Okay', 'Okay')], ['🙂', tr('Gut', 'Good')], ['😄', tr('Sehr gut', 'Very good')]] as const
  /** Wie RunRating.effortLabel in der App. */
  const efforts = [tr('sehr leicht', 'very easy'), tr('sehr leicht', 'very easy'), tr('leicht', 'easy'), tr('leicht', 'easy'), tr('mittel', 'moderate'), tr('mittel', 'moderate'), tr('anstrengend', 'hard'), tr('anstrengend', 'hard'), tr('sehr anstrengend', 'very hard'), tr('maximal', 'maximal')]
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
  <h2>{tr('Deine Bewertung', 'Your rating')}</h2>
  {#if editing}
    <form onsubmit={save}>
      <label>
        <span class="row">{tr('Anstrengung', 'Effort')} <span class="soft">{effort ? tr(`${effort} von 10, ${efforts[effort - 1]}`, `${effort} of 10, ${efforts[effort - 1]}`) : tr('keine Angabe', 'not set')}</span></span>
        <input type="range" min="0" max="10" bind:value={effort} />
      </label>
      <div>
        <p class="row">{tr('Gefühl', 'Feeling')} <span class="soft">{feeling ? feelings[feeling - 1][1] : tr('keine Angabe', 'not set')}</span></p>
        <div class="faces" role="group" aria-label={tr('Gefühl', 'Feeling')}>
          <!-- Nochmaliges Klicken nimmt die Auswahl zurück. -->
          {#each feelings as [symbol, name], i (name)}
            <button type="button" class="face" aria-pressed={feeling === i + 1} aria-label={name} title={name} onclick={() => (feeling = feeling === i + 1 ? 0 : i + 1)}>{symbol}</button>
          {/each}
        </div>
      </div>
      <label>{tr('Notizen', 'Notes')} <textarea bind:value={note} rows="4" maxlength="1000"></textarea></label>
      {#if error}<p class="error" role="alert">{error}</p>{/if}
      <div class="actions">
        <button class="main" disabled={busy}>{tr('Speichern', 'Save')}</button>
        <button type="button" onclick={() => (editing = false)} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
      </div>
    </form>
  {:else}
    {#if rating}
      <dl>
        {#if rating.effort !== null}<div><dt>{tr('Anstrengung', 'Effort')}</dt><dd>{tr(`${rating.effort} von 10, ${rating.effortLabel}`, `${rating.effort} of 10, ${rating.effortLabel}`)}</dd></div>{/if}
        {#if rating.feeling !== null}<div><dt>{tr('Gefühl', 'Feeling')}</dt><dd>{rating.symbol} {rating.feeling}</dd></div>{/if}
      </dl>
      {#if rating.note}<p class="note">{rating.note}</p>{/if}
    {:else}
      <p class="soft">{tr('Wie anstrengend war der Lauf, und wie hast du dich gefühlt?', 'How hard was the run, and how did you feel?')}</p>
    {/if}
    <button class="start" onclick={edit}>{rating ? tr('Bearbeiten', 'Edit') : tr('Lauf bewerten', 'Rate this run')}</button>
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
