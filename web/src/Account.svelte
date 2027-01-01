<script lang="ts">
  import { locale, tr } from './lang'
  import LanguageChoice from './LanguageChoice.svelte'
  import { api, type Device, type OwnLogin, type User, shown } from './api'
  import Avatar from './Avatar.svelte'
  import DeleteAccount from './DeleteAccount.svelte'
  import { follow } from './router.svelte'
  import type { Load } from './session'
  import SharedList from './SharedList.svelte'
  import Timezone from './Timezone.svelte'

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

  const time = new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' })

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
      emailDone = email.trim() ? tr(`Wir haben einen Link an ${email.trim()} geschickt. Die Adresse gilt, sobald du ihn öffnest.`, `We have sent a link to ${email.trim()}. The address counts as soon as you open it.`) : tr('Die Adresse ist entfernt.', 'The address has been removed.')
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
    <Avatar {user} />
    <div class="who">
      <h1>{shown(user)}</h1>
      <p class="soft">{tr(`${user.admin ? 'Admin' : 'Nutzer'} · Server ${version}`, `${user.admin ? 'Admin' : 'User'} · Server ${version}`)}</p>
    </div>
    <div class="buttons">
      <a class="button" href="/profil" onclick={follow}>{tr('Profil', 'Profile')}</a>
      <button onclick={leave} disabled={busy}>{tr('Abmelden', 'Sign out')}</button>
    </div>
  </div>
  {#if user.admin}
    <section class="panel head">
      <div>
        <h2>{tr('Verwaltung', 'Administration')}</h2>
        <p class="soft">{tr('Nutzer, Einladungen und Protokoll', 'Users, invitations and activity log')}</p>
      </div>
      <a class="button" href="/verwaltung" onclick={follow}>{tr('Öffnen', 'Open')}</a>
    </section>
  {/if}
  <SharedList timezone={user.timezone} load={request} />
  <LanguageChoice />
  <Timezone {user} load={request} {onchange} />
  <section class="panel">
    <h2>{tr('Angemeldete Geräte', 'Signed-in devices')}</h2>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <ul>
      {#each devices as device (device.id)}
        <li>
          <div>
            <p>{device.name}</p>
            <p class="soft">{device.current ? tr('Dieses Gerät', 'This device') : tr(`Zuletzt aktiv ${time.format(device.lastSeen)}`, `Last active ${time.format(device.lastSeen)}`)}</p>
          </div>
          {#if !device.current}
            <button onclick={() => end(device)} disabled={busy} aria-label={tr(`${device.name} abmelden`, `Sign out ${device.name}`)}>{tr('Abmelden', 'Sign out')}</button>
          {/if}
        </li>
      {/each}
    </ul>
  </section>
  {#if oidc && login}
    <section class="panel">
      <h2>{oidc}</h2>
      {#if !login.hasPassword}
        <p class="soft">{tr(`Du meldest dich über ${oidc} an und hast hier kein eigenes Passwort.`, `You sign in through ${oidc} and have no password of your own here.`)}</p>
      {:else if login.linked && !passwordLogin}
        <p class="soft">{tr(`Dein Konto ist mit ${oidc} verknüpft.`, `Your account is linked with ${oidc}.`)}</p>
      {:else}
        <p class="soft">
          {login.linked ? tr(`Dein Konto ist mit ${oidc} verknüpft.`, `Your account is linked with ${oidc}.`) : tr(`Verknüpfe dein Konto, um dich künftig auch über ${oidc} anzumelden.`, `Link your account to sign in through ${oidc} as well from now on.`)}
        </p>
        <form onsubmit={changeLink}>
          <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
          <label>{tr('Passwort zur Bestätigung', 'Password to confirm')} <input bind:value={linkPassword} type="password" autocomplete="current-password" required /></label>
          {#if linkError}<p class="error" role="alert">{linkError}</p>{/if}
          <button class={{ main: !login.linked }} disabled={busy}>{login.linked ? tr('Verknüpfung lösen', 'Unlink') : tr(`Mit ${oidc} verknüpfen`, `Link with ${oidc}`)}</button>
        </form>
      {/if}
    </section>
  {/if}
  {#if mail && login?.hasPassword}
    <section class="panel">
      <h2>{tr('E-Mail-Adresse', 'Email address')}</h2>
      <p class="soft">{tr(`${login.email ? `Hinterlegt: ${login.email}` : 'Noch keine hinterlegt.'} Über sie kannst du ein vergessenes Passwort zurücksetzen.`, `${login.email ? `On file: ${login.email}` : 'None on file yet.'} You can use it to reset a forgotten password.`)}</p>
      <form onsubmit={changeEmail}>
        <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
        <label>
          {tr('Neue Adresse', 'New address')} <input bind:value={email} type="email" autocomplete="email" required={!login.email} maxlength="254" />
          {#if login.email}<small>{tr('Leer lassen, um die Adresse zu entfernen.', 'Leave empty to remove the address.')}</small>{/if}
        </label>
        <label>{tr('Passwort zur Bestätigung', 'Password to confirm')} <input bind:value={emailPassword} type="password" autocomplete="current-password" required /></label>
        {#if emailError}<p class="error" role="alert">{emailError}</p>{/if}
        {#if emailDone}<p class="done" role="status">{emailDone}</p>{/if}
        <button disabled={busy}>{tr('Adresse speichern', 'Save address')}</button>
      </form>
    </section>
  {/if}
  {#if login?.hasPassword}
    <section class="panel">
      <h2>{tr('Passwort ändern', 'Change password')}</h2>
      <form onsubmit={changePassword}>
        <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
        <label>{tr('Bisheriges Passwort', 'Current password')} <input bind:value={current} type="password" autocomplete="current-password" required /></label>
        <label>
          {tr('Neues Passwort', 'New password')}
          <input bind:value={next} type="password" autocomplete="new-password" required minlength="10" maxlength="200" />
          <small>{tr('Mindestens 10 Zeichen. Alle anderen Geräte werden abgemeldet.', 'At least 10 characters. All other devices will be signed out.')}</small>
        </label>
        {#if passwordError}<p class="error" role="alert">{passwordError}</p>{/if}
        {#if changed}<p class="done" role="status">{tr('Das Passwort ist geändert.', 'The password has been changed.')}</p>{/if}
        <button class="main" disabled={busy}>{tr('Passwort ändern', 'Change password')}</button>
      </form>
    </section>
  {/if}
  {#if login}<DeleteAccount {user} hasPassword={login.hasPassword} load={request} {onleave} />{/if}
</main>

<style>
  .head { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px 16px; }
  .panel.head { flex-wrap: nowrap; }
  .who { flex: 1; min-width: 200px; }
  .buttons { display: flex; gap: 8px; }
  li { display: flex; justify-content: space-between; align-items: center; gap: 16px; padding: 12px 0; border-top: 1px solid var(--line); }
  li:first-child { padding-top: 0; border-top: 0; }
  li:last-child { padding-bottom: 0; }
  form { max-width: 400px; }
</style>
