<script lang="ts">
  import { api, message, type User } from './api'

  let { onenter }: { onenter: (user: User) => void } = $props()
  let name = $state('')
  let password = $state('')
  let error = $state('')
  let busy = $state(false)

  async function submit(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    try {
      onenter(await api<User>('POST', '/login', { name, password }))
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<form class="panel" onsubmit={submit}>
  <h1>Anmelden</h1>
  <label>Name <input bind:value={name} name="username" autocomplete="username" autocapitalize="none" required /></label>
  <label>Passwort <input bind:value={password} name="password" type="password" autocomplete="current-password" required /></label>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <button class="main" disabled={busy}>Anmelden</button>
</form>
