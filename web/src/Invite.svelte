<script lang="ts">
  import { onMount } from 'svelte'
  import { api, message, type User } from './api'

  /** [open]: Registrierung ohne E-Mail, also auch ohne Link. */
  let { open = false, onenter }: { open?: boolean; onenter: (user: User) => void } = $props()
  const token = location.hash.slice(1)
  let checked = $state(false)
  const valid = $derived(open || checked)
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
      onenter(await (open ? api<User>('POST', '/register', { name, password, timezone }) : api<User>('POST', '/invite/accept', { token, name, password, timezone })))
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<form class="panel" onsubmit={submit}>
  <h1>Konto anlegen</h1>
  {#if valid}
    <p class="soft">Wähle einen Namen und ein Passwort. Andere Nutzer sehen deine Läufe nicht.</p>
    <label>Name <input bind:value={name} name="username" autocomplete="username" autocapitalize="none" required minlength="2" maxlength="40" /></label>
    <label>
      Passwort
      <input bind:value={password} name="password" type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
      <small>Mindestens 10 Zeichen.</small>
    </label>
  {/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if valid}<button class="main" disabled={busy}>Konto anlegen</button>{/if}
</form>
