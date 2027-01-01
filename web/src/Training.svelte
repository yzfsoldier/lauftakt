<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type TrainingValues } from './api'
  import { pace } from './format'
  import type { Load } from './session'

  let { load }: { load: Load } = $props()
  let values = $state.raw<TrainingValues>()
  let goal = $state('')
  let target = $state('')
  let cadence = $state<number | null>(null)
  let busy = $state(false)
  let done = $state(false)
  let error = $state('')

  const fetchValues = async () => {
    values = await api<TrainingValues>('GET', '/me/training')
    goal = values.goal ?? ''
    target = values.pace === null ? '' : pace(values.pace)
    cadence = values.cadence
  }
  onMount(() => void load(fetchValues, (text) => (error = text)))

  async function save(event: SubmitEvent) {
    event.preventDefault()
    error = ''
    done = false
    const [, minutes, seconds] = target.trim().match(/^(\d):([0-5]\d)$/) ?? []
    const seconds_ = Number(minutes) * 60 + Number(seconds)
    if (target.trim() && !(seconds_ >= 210 && seconds_ <= 540)) {
      error = tr('Das Zieltempo muss zwischen 3:30 und 9:00 min/km liegen, etwa 5:30.', 'The target pace must be between 3:30 and 9:00 min/km, for example 5:30.')
      return
    }
    busy = true
    await load(async () => {
      await api('POST', '/me/training', { goal: goal.trim() || values?.goal ? goal : null, pace: target.trim() ? seconds_ : null, cadence })
      await fetchValues()
      done = true
    }, (text) => (error = text))
    busy = false
  }
</script>

<section class="panel">
  <h2>{tr('Training', 'Training')}</h2>
  <p class="soft">{tr('Gleicht sich mit der App ab. Es gilt die spätere Änderung.', 'Syncs with the app. The later change counts.')}</p>
  <form onsubmit={save}>
    <label>
      {tr('Dein Ziel', 'Your goal')} <textarea bind:value={goal} rows="2" maxlength="300"></textarea>
      <small>{tr('In eigenen Worten. Danach richten sich die Vorschläge im KI-Bericht.', 'In your own words. The suggestions in the AI report follow it.')}</small>
    </label>
    <label>{tr('Zieltempo in min/km', 'Target pace in min/km')} <input bind:value={target} placeholder="5:30" inputmode="text" maxlength="4" required={values?.pace != null} /></label>
    <label>{tr('Gewohnte Schrittfrequenz', 'Usual cadence')} <input type="number" bind:value={cadence} min="145" max="200" step="1" required={values?.cadence != null} /></label>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    {#if done}<p class="done" role="status">{tr('Gespeichert.', 'Saved.')}</p>{/if}
    <button disabled={busy || !values}>{tr('Speichern', 'Save')}</button>
  </form>
</section>

<style>
  form { max-width: 400px; }
</style>
