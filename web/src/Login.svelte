<script lang="ts">
  import { tr } from './lang'
  import { api, message, type Status, type User } from './api'
  import { follow } from './router.svelte'

  let { status, onenter }: { status: Status; onenter: (user: User) => void } = $props()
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

  async function leave() {
    busy = true
    error = ''
    try {
      const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone
      location.assign((await api<{ url: string }>('POST', '/oidc/login', { timezone })).url)
    } catch (e) {
      error = message(e)
      busy = false
    }
  }
</script>

<!-- Wer mit „Zurück“ vom Anbieter kommt, bekommt die Seite so, wie er sie verlassen hat. -->
<svelte:window onpageshow={() => (busy = false)} />

<div class="panel">
  <h1>{tr('Anmelden', 'Sign in')}</h1>
  {#if status.oidc}<button class="main" onclick={leave} disabled={busy}>{tr(`Mit ${status.oidc} anmelden`, `Sign in with ${status.oidc}`)}</button>{/if}
  {#if status.oidc && status.passwordLogin}<p class="soft">{tr('oder mit Passwort', 'or with a password')}</p>{/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if status.passwordLogin}
    <form onsubmit={submit}>
      <label>{tr('Benutzername', 'Username')} <input bind:value={name} name="username" autocomplete="username" autocapitalize="none" required /></label>
      <label>{tr('Passwort', 'Password')} <input bind:value={password} name="password" type="password" autocomplete="current-password" required /></label>
      <button class={{ main: !status.oidc }} disabled={busy}>{tr('Anmelden', 'Sign in')}</button>
    </form>
    {#if status.mail}<a href="/passwort-vergessen" onclick={follow}>{tr('Passwort vergessen?', 'Forgot your password?')}</a>{/if}
    {#if status.registration}<a href="/registrieren" onclick={follow}>{tr('Konto erstellen', 'Create account')}</a>{/if}
  {/if}
</div>
