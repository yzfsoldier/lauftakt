<script lang="ts">
  import { api, message, type User } from './api'

  let { onenter }: { onenter: (user: User) => void } = $props()
  let code = $state('')
  let name = $state('')
  let password = $state('')
  let error = $state('')
  let busy = $state(false)

  async function submit(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    try {
      const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone
      onenter(await api<User>('POST', '/setup', { code, name, password, timezone }))
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<form class="panel" onsubmit={submit}>
  <h1>Server einrichten</h1>
  <p class="soft">Lege dein Konto an. Es verwaltet später auch die anderen Nutzer.</p>
  <label>
    Einrichtungscode
    <input bind:value={code} name="code" autocomplete="off" autocapitalize="none" spellcheck="false" required />
    <small>Steht im Log des Servers und gilt bis zum nächsten Start.</small>
  </label>
  <label>Name <input bind:value={name} name="username" autocomplete="username" autocapitalize="none" required minlength="2" maxlength="40" /></label>
  <label>
    Passwort
    <input bind:value={password} name="password" type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
    <small>Mindestens 10 Zeichen.</small>
  </label>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <button class="main" disabled={busy}>Konto anlegen</button>
</form>
