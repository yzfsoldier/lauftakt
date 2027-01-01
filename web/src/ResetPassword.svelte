<script lang="ts">
  import { tr } from './lang'
  import { api, message, type User } from './api'

  let { onenter }: { onenter: (user: User) => void } = $props()
  const token = location.hash.slice(1)
  let password = $state('')
  let error = $state('')
  let busy = $state(false)

  async function submit(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    try {
      onenter(await api<User>('POST', '/password/reset', { token, password }))
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<form class="panel" onsubmit={submit}>
  <h1>{tr('Neues Passwort', 'New password')}</h1>
  <label>
    {tr('Neues Passwort', 'New password')}
    <input bind:value={password} type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
    <small>{tr('Mindestens 10 Zeichen. Alle anderen Geräte werden abgemeldet.', 'At least 10 characters. All other devices will be signed out.')}</small>
  </label>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <button class="main" disabled={busy}>{tr('Passwort speichern', 'Save password')}</button>
</form>
