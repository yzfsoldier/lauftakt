<script lang="ts">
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
  <h1>{purpose === 'password' ? 'Passwort vergessen' : 'Konto erstellen'}</h1>
  {#if sent}
    <p class="done" role="status">Sieh in dein Postfach.</p>
    <p class="soft">
      {#if purpose === 'password'}
        Gehört dazu ein Konto mit bestätigter E-Mail-Adresse, ist ein Link unterwegs. Er gilt eine Stunde. Kommt nichts an, kann dir der Admin
        ein neues Passwort geben.
      {:else}
        Der Link zum Anlegen deines Kontos ist unterwegs. Er gilt 24 Stunden.
      {/if}
    </p>
  {:else}
    {#if purpose === 'password'}
      <label>Name oder E-Mail-Adresse <input bind:value name="username" autocomplete="username" autocapitalize="none" required maxlength="254" /></label>
    {:else}
      <label>
        E-Mail-Adresse
        <input bind:value type="email" name="email" autocomplete="email" required maxlength="254" />
        <small>Du bekommst einen Link, über den du Name und Passwort wählst.</small>
      </label>
    {/if}
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <button class="main" disabled={busy}>Link anfordern</button>
  {/if}
  <a href="/" onclick={follow}>Zur Anmeldung</a>
</form>
