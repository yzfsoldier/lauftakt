<script lang="ts">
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
      error = 'Das Zieltempo muss zwischen 3:30 und 9:00 min/km liegen, etwa 5:30.'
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
  <h2>Training</h2>
  <p class="soft">Gleicht sich mit der App ab. Es gilt die spätere Änderung.</p>
  <form onsubmit={save}>
    <label>
      Dein Ziel <textarea bind:value={goal} rows="2" maxlength="300"></textarea>
      <small>In eigenen Worten. Danach richten sich die Vorschläge im KI-Bericht.</small>
    </label>
    <label>Zieltempo in min/km <input bind:value={target} placeholder="5:30" inputmode="text" maxlength="4" required={values?.pace != null} /></label>
    <label>Gewohnte Schrittfrequenz <input type="number" bind:value={cadence} min="145" max="200" step="1" required={values?.cadence != null} /></label>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    {#if done}<p class="done" role="status">Gespeichert.</p>{/if}
    <button disabled={busy || !values}>Speichern</button>
  </form>
</section>

<style>
  form { max-width: 400px; }
</style>
