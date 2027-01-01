<script lang="ts">
  import { tr } from './lang'
  import { api, message } from './api'
  import { follow } from './router.svelte'

  /** Fordert einen Link per Mail an: für ein neues Passwort oder ein neues Konto. */
  let { purpose }: { purpose: 'password' | 'account' } = $props()
  let value = $state('')
  let sent = $state(false)
  let error = $state('')
  let busy = $state(false)

  async function submit(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    try {
      if (purpose === 'password') await api('POST', '/password/forgot', { name: value })
      else await api('POST', '/register/mail', { email: value })
      sent = true
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<form class="panel" onsubmit={submit}>
  <h1>{purpose === 'password' ? tr('Passwort vergessen', 'Forgot password') : tr('Konto erstellen', 'Create account')}</h1>
  {#if sent}
    <p class="done" role="status">{tr('Sieh in dein Postfach.', 'Check your inbox.')}</p>
    <p class="soft">
      {#if purpose === 'password'}
        {tr('Gehört dazu ein Konto mit bestätigter E-Mail-Adresse, ist ein Link unterwegs. Er gilt eine Stunde. Kommt nichts an, kann dir der Admin ein neues Passwort geben.', 'If there is an account with a confirmed email address, a link is on its way. It works for one hour. If nothing arrives, the admin can give you a new password.')}
      {:else}
        {tr('Der Link zum Anlegen deines Kontos ist unterwegs. Er gilt 24 Stunden.', 'The link to create your account is on its way. It works for 24 hours.')}
      {/if}
    </p>
  {:else}
    {#if purpose === 'password'}
      <label>{tr('Benutzername oder E-Mail-Adresse', 'Username or email address')} <input bind:value name="username" autocomplete="username" autocapitalize="none" required maxlength="254" /></label>
    {:else}
      <label>
        {tr('E-Mail-Adresse', 'Email address')}
        <input bind:value type="email" name="email" autocomplete="email" required maxlength="254" />
        <small>{tr('Du bekommst einen Link, über den du Name und Passwort wählst.', 'You will get a link to choose your name and password.')}</small>
      </label>
    {/if}
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <button class="main" disabled={busy}>{tr('Link anfordern', 'Request link')}</button>
  {/if}
  <a href="/" onclick={follow}>{tr('Zur Anmeldung', 'To the sign-in')}</a>
</form>
