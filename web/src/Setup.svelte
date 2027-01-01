<script lang="ts">
  import { tr } from './lang'
  import { api, message, type User } from './api'
  import NameFields from './NameFields.svelte'

  let { onenter }: { onenter: (user: User) => void } = $props()
  let code = $state('')
  let first = $state('')
  let last = $state('')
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
      onenter(await api<User>('POST', '/setup', { code, name, password, timezone, firstName: first, lastName: last }))
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<form class="panel" onsubmit={submit}>
  <h1>{tr('Server einrichten', 'Set up the server')}</h1>
  <p class="soft">{tr('Lege dein Konto an. Es verwaltet später auch die anderen Nutzer.', 'Create your account. It will also manage the other users later.')}</p>
  <label>
    {tr('Einrichtungscode', 'Setup code')}
    <input bind:value={code} name="code" autocomplete="off" autocapitalize="none" spellcheck="false" required />
    <small>{tr('Steht im Log des Servers und gilt bis zum nächsten Start.', 'You will find it in the server log. It works until the next start.')}</small>
  </label>
  <NameFields bind:first bind:last />
  <label>{tr('Benutzername', 'Username')} <input bind:value={name} name="username" autocomplete="username" autocapitalize="none" required minlength="2" maxlength="40" /></label>
  <label>
    {tr('Passwort', 'Password')}
    <input bind:value={password} name="password" type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
    <small>{tr('Mindestens 10 Zeichen.', 'At least 10 characters.')}</small>
  </label>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <button class="main" disabled={busy}>{tr('Konto anlegen', 'Create account')}</button>
</form>
