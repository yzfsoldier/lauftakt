<script lang="ts">
  import { api, type User } from './api'
  import type { Load } from './session'

  let { user, load, onchange }: { user: User; load: Load; onchange: (user: User) => void } = $props()
  const own = Intl.DateTimeFormat().resolvedOptions().timeZone
  // svelte-ignore state_referenced_locally
  const zones = [...new Set([user.timezone, own, ...Intl.supportedValuesOf('timeZone')])].sort()
  // svelte-ignore state_referenced_locally
  let chosen = $state(user.timezone)
  let busy = $state(false)
  let error = $state('')
  let done = $state(false)

  async function save(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    done = false
    await load(async () => {
      onchange(await api<User>('POST', '/me/timezone', { timezone: chosen }))
      done = true
    }, (text) => (error = text))
    busy = false
  }
</script>

<section class="panel">
  <h2>Zeitzone</h2>
  <p class="soft">Sie bestimmt Uhrzeiten, Tage und Wochen im Web. Auf dem Handy gilt dessen eigene.</p>
  <form onsubmit={save}>
    <label>
      Zeitzone
      <select bind:value={chosen}>
        {#each zones as zone (zone)}<option value={zone}>{zone.replaceAll('_', ' ')}{zone === own ? ' (dieses Gerät)' : ''}</option>{/each}
      </select>
    </label>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    {#if done && chosen === user.timezone}<p class="done" role="status">Die Zeitzone ist geändert.</p>{/if}
    <button disabled={busy || chosen === user.timezone}>Zeitzone speichern</button>
  </form>
</section>

<style>
  form { max-width: 400px; }
</style>
