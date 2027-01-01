<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, message, type User } from './api'
  import NameFields from './NameFields.svelte'

  /** [open]: Registrierung ohne E-Mail, also auch ohne Link. */
  let { open = false, onenter }: { open?: boolean; onenter: (user: User) => void } = $props()
  const token = location.hash.slice(1)
  let checked = $state(false)
  const valid = $derived(open || checked)
  let first = $state('')
  let last = $state('')
  let name = $state('')
  let password = $state('')
  let error = $state('')
  let busy = $state(false)

  onMount(async () => {
    if (open) return
    try {
      await api('POST', '/invite', { token })
      checked = true
    } catch (e) {
      error = message(e)
    }
  })

  async function submit(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    try {
      const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone
      const account = { name, password, timezone, firstName: first, lastName: last }
      onenter(await (open ? api<User>('POST', '/register', account) : api<User>('POST', '/invite/accept', { token, ...account })))
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<form class="panel" onsubmit={submit}>
  <h1>{tr('Konto anlegen', 'Create account')}</h1>
  {#if valid}
    <p class="soft">{tr('Wähle einen Benutzernamen und ein Passwort. Andere Nutzer sehen deine Läufe nicht.', 'Choose a username and a password. Other users cannot see your runs.')}</p>
    <NameFields bind:first bind:last />
    <label>{tr('Benutzername', 'Username')} <input bind:value={name} name="username" autocomplete="username" autocapitalize="none" required minlength="2" maxlength="40" /></label>
    <label>
      {tr('Passwort', 'Password')}
      <input bind:value={password} name="password" type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
      <small>{tr('Mindestens 10 Zeichen.', 'At least 10 characters.')}</small>
    </label>
  {/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if valid}<button class="main" disabled={busy}>{tr('Konto anlegen', 'Create account')}</button>{/if}
</form>
