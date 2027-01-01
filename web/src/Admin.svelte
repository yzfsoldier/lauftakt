<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type Administration, type ManagedUser, shown } from './api'
  import { bytes, dateTime } from './format'
  import { follow } from './router.svelte'
  import type { Load } from './session'

  let { timezone, version, oidc, mail, load }: { timezone: string; version: string; oidc: string | null; mail: boolean; load: Load } = $props()
  let data = $state.raw<Administration>()
  let error = $state('')
  let busy = $state(false)
  let opened = $state<number | null>(null)
  let confirm = $state('')
  let name = $state('')
  let email = $state('')
  let sent = $state('')
  /** Passwort oder Link zum Weitergeben. Wird nur dieses eine Mal angezeigt. */
  let secret = $state<{ title: string; text: string } | null>(null)
  let copied = $state(false)

  const time = (ms: number) => dateTime(ms, timezone)
  const fail = (text: string) => (error = text)
  const refresh = async () => {
    data = await api<Administration>('GET', '/admin')
  }
  onMount(() => void load(refresh, fail))

  async function run(action: () => Promise<void>) {
    busy = true
    error = ''
    secret = null
    copied = false
    sent = ''
    await load(action, fail)
    // Auch nach einem Fehler, denn dann war die Anzeige oft veraltet.
    const problem = error
    await load(refresh, fail)
    error ||= problem
    busy = false
  }

  const set = (user: ManagedUser, what: 'lock' | 'admin', on: boolean) => run(() => api('POST', `/admin/users/${user.id}/${what}`, { on }))
  const logout = (user: ManagedUser) => run(() => api('POST', `/admin/users/${user.id}/logout`))
  const setPasswords = (on: boolean) => run(() => api('POST', '/admin/password-login', { on }))
  const revoke = (id: number) => run(() => api('DELETE', `/admin/invites/${id}`))

  const reset = (user: ManagedUser) =>
    run(async () => {
      const { password } = await api<{ password: string }>('POST', `/admin/users/${user.id}/password`)
      secret = { title: tr(`Neues Passwort für ${shown(user)}`, `New password for ${shown(user)}`), text: password }
    })
  const remove = (event: SubmitEvent, user: ManagedUser) => {
    event.preventDefault()
    if (confirm.trim().toLowerCase() !== user.name) return void (error = tr('Der eingegebene Benutzername stimmt nicht.', 'The username you entered is wrong.'))
    return run(async () => {
      await api('DELETE', `/admin/users/${user.id}`)
      opened = null
      confirm = ''
    })
  }
  const invite = () =>
    run(async () => {
      const { url } = await api<{ url: string }>('POST', '/admin/invites', {})
      secret = { title: tr('Einladungslink, gilt einmal und 7 Tage lang', 'Invitation link, works once and for 7 days'), text: url }
    })
  const inviteByMail = (event: SubmitEvent) => {
    event.preventDefault()
    return run(async () => {
      await api('POST', '/admin/invites', { email })
      sent = tr(`Die Einladung an ${email.trim()} ist unterwegs.`, `The invitation to ${email.trim()} is on its way.`)
      email = ''
    })
  }
  const create = (event: SubmitEvent) => {
    event.preventDefault()
    return run(async () => {
      const { password } = await api<{ password: string }>('POST', '/admin/users', { name })
      secret = { title: tr(`Passwort für ${name.trim().toLowerCase()}`, `Password for ${name.trim().toLowerCase()}`), text: password }
      name = ''
    })
  }
  async function copy() {
    if (!secret) return
    try {
      await navigator.clipboard.writeText(secret.text)
      copied = true
    } catch {
      error = tr('Kopieren geht hier nicht. Bitte den Text markieren.', 'Copying does not work here. Please select the text.')
    }
  }
  const toggle = (user: ManagedUser) => {
    opened = opened === user.id ? null : user.id
    confirm = ''
  }
</script>

<main>
  <a class="back" href="/account" onclick={follow}>{tr('← Konto', '← Account')}</a>
  <div>
    <h1>{tr('Verwaltung', 'Administration')}</h1>
    <p class="soft">{tr(`Server ${version}${data ? ` · ${bytes(data.freeBytes)} frei` : ''}`, `Server ${version}${data ? ` · ${bytes(data.freeBytes)} free` : ''}`)}</p>
    {#if data}
      {#if data.backupAt !== null && Date.now() - data.backupAt < 2 * 86_400_000}
        <p class="soft">{tr(`Datenbank zuletzt gesichert: ${time(data.backupAt)}`, `Database last backed up: ${time(data.backupAt)}`)}</p>
      {:else}
        <p class="error" role="alert">
          {tr(`${data.backupAt === null ? 'Die Datenbank ist noch nicht gesichert.' : `Die letzte Kopie der Datenbank ist vom ${time(data.backupAt)}.`} Der Grund steht im Log des Containers.`, `${data.backupAt === null ? 'The database has not been backed up yet.' : `The last copy of the database is from ${time(data.backupAt)}.`} The container log tells you why.`)}
        </p>
      {/if}
    {/if}
  </div>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if secret}
    <section class="panel" role="status">
      <h2>{secret.title}</h2>
      <p class="secret">{secret.text}</p>
      <div class="row">
        <button class="main" onclick={copy}>{copied ? tr('Kopiert', 'Copied') : tr('Kopieren', 'Copy')}</button>
        <button onclick={() => (secret = null)}>{tr('Ausblenden', 'Hide')}</button>
      </div>
      <p class="soft">{tr('Wird nur jetzt angezeigt. Gib es auf einem sicheren Weg weiter.', 'Shown only now. Pass it on in a safe way.')}</p>
    </section>
  {/if}
  {#if data}
    <section class="panel">
      <h2>{tr('Nutzer', 'Users')}</h2>
      <ul>
        {#each data.users as user (user.id)}
          <li>
            <div class="line">
              <div>
                <p><b>{[user.firstName, user.lastName].filter(Boolean).join(' ') || user.name}</b>{user.self ? tr(' (du)', ' (you)') : ''}{user.admin ? tr(' · Admin', ' · Admin') : ''}{#if user.locked}{' · '}<span class="error">{tr('Gesperrt', 'Locked')}</span>{/if}</p>
                <p class="soft">
                  {user.firstName || user.lastName ? tr(`Benutzername ${user.name} · `, `Username ${user.name} · `) : ''}{user.lastSeen === null ? tr('Noch nie angemeldet', 'Never signed in') : tr(`Zuletzt aktiv ${time(user.lastSeen)}`, `Last active ${time(user.lastSeen)}`)} ·
                  {user.devices === 1 ? tr('1 Gerät', '1 device') : tr(`${user.devices} Geräte`, `${user.devices} devices`)} · {bytes(user.bytes)}{user.linked && oidc ? ` · ${oidc}` : ''}{user.email ? ` · ${user.email}` : ''}
                </p>
              </div>
              {#if !user.self}<button onclick={() => toggle(user)} aria-expanded={opened === user.id} aria-label={tr(`${shown(user)} bearbeiten`, `Edit ${shown(user)}`)}>{tr('Bearbeiten', 'Edit')}</button>{/if}
            </div>
            {#if opened === user.id}
              <div class="row">
                <button onclick={() => set(user, 'admin', !user.admin)} disabled={busy}>{user.admin ? tr('Admin-Rechte entziehen', 'Remove admin rights') : tr('Zum Admin machen', 'Make admin')}</button>
                <button onclick={() => set(user, 'lock', !user.locked)} disabled={busy}>{user.locked ? tr('Entsperren', 'Unlock') : tr('Sperren', 'Lock')}</button>
                <button onclick={() => logout(user)} disabled={busy || !user.devices}>{tr('Alle Geräte abmelden', 'Sign out all devices')}</button>
                <button onclick={() => reset(user)} disabled={busy}>{tr('Passwort zurücksetzen', 'Reset password')}</button>
              </div>
              <form onsubmit={(event) => remove(event, user)}>
                <label>
                  {tr('Konto löschen', 'Delete account')}
                  <input bind:value={confirm} autocomplete="off" autocapitalize="none" spellcheck="false" required placeholder={user.name} />
                  <small>{tr(`Löscht auch alle Läufe von ${shown(user)}, endgültig. Zum Bestätigen den Benutzernamen „${user.name}“ eingeben.`, `Also deletes all runs of ${shown(user)}, permanently. Enter the username “${user.name}” to confirm.`)}</small>
                </label>
                <button disabled={busy}>{tr('Endgültig löschen', 'Delete permanently')}</button>
              </form>
            {/if}
          </li>
        {/each}
      </ul>
    </section>
    <section class="panel">
      <h2>{tr('Neue Nutzer', 'New users')}</h2>
      {#if data.passwordLogin}
        <p class="soft">{tr('Mit einem Einladungslink wählt die Person Benutzername und Passwort selbst.', 'With an invitation link, people choose their own username and password.')}</p>
        <button class="main start" onclick={invite} disabled={busy}>{tr('Einladungslink erstellen', 'Create invitation link')}</button>
        {#if mail}
          <form onsubmit={inviteByMail}>
            <label>{tr('Oder Einladung per Mail schicken', 'Or send an invitation by email')} <input bind:value={email} type="email" placeholder="name@example.de" autocomplete="off" required maxlength="254" /></label>
            <button disabled={busy}>{tr('Einladung schicken', 'Send invitation')}</button>
          </form>
          {#if sent}<p class="done" role="status">{sent}</p>{/if}
        {/if}
        {#if data.invites.length}
          <ul>
            {#each data.invites as open (open.id)}
              <li class="line">
                <p class="soft">{tr(`Offene Einladung von ${open.createdBy}${open.email ? ` an ${open.email}` : ''}, gilt bis ${time(open.expiresAt)}`, `Open invitation from ${open.createdBy}${open.email ? ` to ${open.email}` : ''}, valid until ${time(open.expiresAt)}`)}</p>
                <button onclick={() => revoke(open.id)} disabled={busy}>{tr('Zurückziehen', 'Withdraw')}</button>
              </li>
            {/each}
          </ul>
        {/if}
        <form onsubmit={create}>
          <label>
            {tr('Oder Konto selbst anlegen', 'Or create an account yourself')}
            <input bind:value={name} placeholder={tr('Benutzername', 'Username')} autocomplete="off" autocapitalize="none" required minlength="2" maxlength="40" />
            <small>{tr('Das Passwort denkt sich der Server aus.', 'The server makes up the password.')}</small>
          </label>
          <button disabled={busy}>{tr('Konto anlegen', 'Create account')}</button>
        </form>
      {:else}
        <p class="soft">{tr(`Neue Nutzer kommen über ${oidc}, weil die Anmeldung mit Passwort ausgeschaltet ist.`, `New users come through ${oidc}, because signing in with a password is switched off.`)}</p>
      {/if}
    </section>
    {#if oidc}
      <section class="panel">
        <h2>{tr('Anmeldung mit Passwort', 'Sign-in with password')}</h2>
        <p class="soft">
          {#if !data.passwordLogin}{tr(`Ausgeschaltet. Alle melden sich über ${oidc} an.`, `Switched off. Everyone signs in through ${oidc}.`)}
          {:else if data.canDisablePasswords}{tr(`Eingeschaltet. Ohne sie kommt nur noch herein, wer mit ${oidc} verknüpft ist.`, `Switched on. Without it, only people linked with ${oidc} can get in.`)}
          {:else}{tr(`Eingeschaltet. Zum Ausschalten musst du selbst über ${oidc} angemeldet sein, damit du dich nicht aussperrst.`, `Switched on. To switch it off, you have to be signed in through ${oidc} yourself, so that you do not lock yourself out.`)}{/if}
        </p>
        <button class="start" onclick={() => setPasswords(!data!.passwordLogin)} disabled={busy || (data.passwordLogin && !data.canDisablePasswords)}>
          {data.passwordLogin ? tr('Ausschalten', 'Switch off') : tr('Einschalten', 'Switch on')}
        </button>
      </section>
    {/if}
    <section class="panel">
      <h2>{tr('Protokoll', 'Activity log')}</h2>
      {#if data.log.length}
        <ul>
          {#each data.log as entry, i (i)}<li><p>{entry.action}</p><p class="soft">{time(entry.at)} · {entry.actor}</p></li>{/each}
        </ul>
      {:else}
        <p class="soft">{tr('Noch keine Änderungen', 'No changes yet')}</p>
      {/if}
    </section>
  {/if}
</main>

<style>
  .back, .start { justify-self: start; }
  .row { display: flex; flex-wrap: wrap; gap: 8px; }
  .line { display: flex; justify-content: space-between; align-items: center; gap: 16px; }
  li { display: grid; gap: 16px; padding: 12px 0; border-top: 1px solid var(--line); }
  li.line { display: flex; }
  li:first-child { padding-top: 0; border-top: 0; }
  li:last-child { padding-bottom: 0; }
  form { max-width: 400px; justify-items: start; }
  form label { width: 100%; }
  .secret { padding: 12px 14px; border-radius: 12px; background: var(--field); font-family: ui-monospace, monospace; overflow-wrap: anywhere; user-select: all; }
</style>
