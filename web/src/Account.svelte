<script lang="ts">
  import { api, type Device, type OwnLogin, type User } from './api'
  import DeleteAccount from './DeleteAccount.svelte'
  import { follow } from './router.svelte'
  import type { Load } from './session'
  import SharedList from './SharedList.svelte'
  import ShoeList from './ShoeList.svelte'
  import Timezone from './Timezone.svelte'
  import Training from './Training.svelte'

  let { user, version, oidc, passwordLogin, mail, onleave, onchange, load: request }: {
    user: User; version: string; oidc: string | null; passwordLogin: boolean; mail: boolean; onleave: () => void; onchange: (user: User) => void; load: Load
  } = $props()
  let devices = $state<Device[]>([])
  let current = $state('')
  let next = $state('')
  let changed = $state(false)
  let passwordError = $state('')
  let error = $state('')
  let busy = $state(false)
  let login = $state<OwnLogin>()
  let linkPassword = $state('')
  let email = $state('')
  let emailPassword = $state('')
  let emailError = $state('')
  let emailDone = $state('')
  let linkError = $state('')

  const time = new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeStyle: 'short' })

  async function run(action: () => Promise<void>, fail: (text: string) => void) {
    busy = true
    await request(action, fail)
    busy = false
  }

  const load = async () => {
    ;[devices, login] = await Promise.all([api<Device[]>('GET', '/me/devices'), api<OwnLogin>('GET', '/me/login')])
  }

  const leave = () =>
    run(async () => {
      await api('POST', '/logout')
      onleave()
    }, (text) => (error = text))

  const end = (device: Device) => {
    error = ''
    return run(async () => {
      await api('DELETE', `/me/devices/${device.id}`)
      await load()
    }, (text) => (error = text))
  }

  function changePassword(event: SubmitEvent) {
    event.preventDefault()
    passwordError = ''
    changed = false
    run(async () => {
      await api('POST', '/me/password', { current, new: next })
      current = next = ''
      changed = true
      await load()
    }, (text) => (passwordError = text))
  }

  function changeEmail(event: SubmitEvent) {
    event.preventDefault()
    emailError = emailDone = ''
    run(async () => {
      await api('POST', '/me/email', { email, password: emailPassword })
      emailDone = email.trim() ? `Wir haben einen Link an ${email.trim()} geschickt. Die Adresse gilt, sobald du ihn öffnest.` : 'Die Adresse ist entfernt.'
      email = emailPassword = ''
      await load()
    }, (text) => (emailError = text))
  }

  function changeLink(event: SubmitEvent) {
    event.preventDefault()
    linkError = ''
    run(async () => {
      if (login?.linked) {
        await api('POST', '/me/oidc/remove', { password: linkPassword })
        await load()
      } else {
        location.assign((await api<{ url: string }>('POST', '/me/oidc', { password: linkPassword })).url)
      }
      linkPassword = ''
    }, (text) => (linkError = text))
  }

  run(load, (text) => (error = text))
</script>

<main>
  <div class="head">
    <div>
      <h1>{user.name}</h1>
      <p class="soft">{user.admin ? 'Admin' : 'Nutzer'} · Server {version}</p>
    </div>
    <button onclick={leave} disabled={busy}>Abmelden</button>
  </div>
  {#if user.admin}
    <section class="panel head">
      <div>
        <h2>Verwaltung</h2>
        <p class="soft">Nutzer, Einladungen und Protokoll</p>
      </div>
      <a class="button" href="/verwaltung" onclick={follow}>Öffnen</a>
    </section>
  {/if}
  <Training load={request} />
  <ShoeList load={request} />
  <SharedList timezone={user.timezone} load={request} />
  <Timezone {user} load={request} {onchange} />
  <section class="panel">
    <h2>Angemeldete Geräte</h2>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <ul>
      {#each devices as device (device.id)}
        <li>
          <div>
            <p>{device.name}</p>
            <p class="soft">{device.current ? 'Dieses Gerät' : `Zuletzt aktiv ${time.format(device.lastSeen)}`}</p>
          </div>
          {#if !device.current}
            <button onclick={() => end(device)} disabled={busy} aria-label="{device.name} abmelden">Abmelden</button>
          {/if}
        </li>
      {/each}
    </ul>
  </section>
  {#if oidc && login}
    <section class="panel">
      <h2>{oidc}</h2>
      {#if !login.hasPassword}
        <p class="soft">Du meldest dich über {oidc} an und hast hier kein eigenes Passwort.</p>
      {:else if login.linked && !passwordLogin}
        <p class="soft">Dein Konto ist mit {oidc} verknüpft.</p>
      {:else}
        <p class="soft">
          {login.linked ? `Dein Konto ist mit ${oidc} verknüpft.` : `Verknüpfe dein Konto, um dich künftig auch über ${oidc} anzumelden.`}
        </p>
        <form onsubmit={changeLink}>
          <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
          <label>Passwort zur Bestätigung <input bind:value={linkPassword} type="password" autocomplete="current-password" required /></label>
          {#if linkError}<p class="error" role="alert">{linkError}</p>{/if}
          <button class={{ main: !login.linked }} disabled={busy}>{login.linked ? 'Verknüpfung lösen' : `Mit ${oidc} verknüpfen`}</button>
        </form>
      {/if}
    </section>
  {/if}
  {#if mail && login?.hasPassword}
    <section class="panel">
      <h2>E-Mail-Adresse</h2>
      <p class="soft">{login.email ? `Hinterlegt: ${login.email}` : 'Noch keine hinterlegt.'} Über sie kannst du ein vergessenes Passwort zurücksetzen.</p>
      <form onsubmit={changeEmail}>
        <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
        <label>
          Neue Adresse <input bind:value={email} type="email" autocomplete="email" required={!login.email} maxlength="254" />
          {#if login.email}<small>Leer lassen, um die Adresse zu entfernen.</small>{/if}
        </label>
        <label>Passwort zur Bestätigung <input bind:value={emailPassword} type="password" autocomplete="current-password" required /></label>
        {#if emailError}<p class="error" role="alert">{emailError}</p>{/if}
        {#if emailDone}<p class="done" role="status">{emailDone}</p>{/if}
        <button disabled={busy}>Adresse speichern</button>
      </form>
    </section>
  {/if}
  {#if login?.hasPassword}
    <section class="panel">
      <h2>Passwort ändern</h2>
      <form onsubmit={changePassword}>
        <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
        <label>Bisheriges Passwort <input bind:value={current} type="password" autocomplete="current-password" required /></label>
        <label>
          Neues Passwort
          <input bind:value={next} type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
          <small>Mindestens 10 Zeichen. Alle anderen Geräte werden abgemeldet.</small>
        </label>
        {#if passwordError}<p class="error" role="alert">{passwordError}</p>{/if}
        {#if changed}<p class="done" role="status">Das Passwort ist geändert.</p>{/if}
        <button class="main" disabled={busy}>Passwort ändern</button>
      </form>
    </section>
  {/if}
  {#if login}<DeleteAccount {user} hasPassword={login.hasPassword} load={request} {onleave} />{/if}
</main>

<style>
  .head { display: flex; justify-content: space-between; align-items: center; gap: 16px; }
  li { display: flex; justify-content: space-between; align-items: center; gap: 16px; padding: 12px 0; border-top: 1px solid var(--line); }
  li:first-child { padding-top: 0; border-top: 0; }
  li:last-child { padding-bottom: 0; }
  form { max-width: 400px; }
</style>
