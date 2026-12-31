<script lang="ts">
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
  <h1>Neues Passwort</h1>
  <label>
    Neues Passwort
    <input bind:value={password} type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
    <small>Mindestens 10 Zeichen. Alle anderen Geräte werden abgemeldet.</small>
  </label>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <button class="main" disabled={busy}>Passwort speichern</button>
</form>
