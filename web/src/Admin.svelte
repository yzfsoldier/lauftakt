<script lang="ts">
  import { onMount } from 'svelte'
  import { api, type Administration, type ManagedUser } from './api'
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
      secret = { title: `Neues Passwort für ${user.name}`, text: password }
    })
  const remove = (event: SubmitEvent, user: ManagedUser) => {
    event.preventDefault()
    if (confirm.trim().toLowerCase() !== user.name) return void (error = 'Der eingegebene Name stimmt nicht.')
    return run(async () => {
      await api('DELETE', `/admin/users/${user.id}`)
      opened = null
      confirm = ''
    })
  }
  const invite = () =>
    run(async () => {
      const { url } = await api<{ url: string }>('POST', '/admin/invites', {})
      secret = { title: 'Einladungslink, gilt einmal und 7 Tage lang', text: url }
    })
  const inviteByMail = (event: SubmitEvent) => {
    event.preventDefault()
    return run(async () => {
      await api('POST', '/admin/invites', { email })
      sent = `Die Einladung an ${email.trim()} ist unterwegs.`
      email = ''
    })
  }
  const create = (event: SubmitEvent) => {
    event.preventDefault()
    return run(async () => {
      const { password } = await api<{ password: string }>('POST', '/admin/users', { name })
      secret = { title: `Passwort für ${name.trim().toLowerCase()}`, text: password }
      name = ''
    })
  }
  async function copy() {
    if (!secret) return
    try {
      await navigator.clipboard.writeText(secret.text)
      copied = true
    } catch {
      error = 'Kopieren geht hier nicht. Bitte den Text markieren.'
    }
  }
  const toggle = (user: ManagedUser) => {
    opened = opened === user.id ? null : user.id
    confirm = ''
  }
</script>

<main>
  <a class="back" href="/konto" onclick={follow}>← Konto</a>
  <div>
    <h1>Verwaltung</h1>
    <p class="soft">Server {version}{data ? ` · ${bytes(data.freeBytes)} frei` : ''}</p>
    {#if data}
      {#if data.backupAt !== null && Date.now() - data.backupAt < 2 * 86_400_000}
        <p class="soft">Datenbank zuletzt gesichert: {time(data.backupAt)}</p>
      {:else}
        <p class="error" role="alert">
          {data.backupAt === null ? 'Die Datenbank ist noch nicht gesichert.' : `Die letzte Kopie der Datenbank ist vom ${time(data.backupAt)}.`} Der Grund steht im Log des Containers.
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
        <button class="main" onclick={copy}>{copied ? 'Kopiert' : 'Kopieren'}</button>
        <button onclick={() => (secret = null)}>Ausblenden</button>
      </div>
      <p class="soft">Wird nur jetzt angezeigt. Gib es auf einem sicheren Weg weiter.</p>
    </section>
  {/if}
  {#if data}
    <section class="panel">
      <h2>Nutzer</h2>
      <ul>
        {#each data.users as user (user.id)}
          <li>
            <div class="line">
              <div>
                <p><b>{user.name}</b>{user.self ? ' (du)' : ''}{user.admin ? ' · Admin' : ''}{#if user.locked}{' · '}<span class="error">Gesperrt</span>{/if}</p>
                <p class="soft">
                  {user.lastSeen === null ? 'Noch nie angemeldet' : `Zuletzt aktiv ${time(user.lastSeen)}`} ·
                  {user.devices === 1 ? '1 Gerät' : `${user.devices} Geräte`} · {bytes(user.bytes)}{user.linked && oidc ? ` · ${oidc}` : ''}{user.email ? ` · ${user.email}` : ''}
                </p>
              </div>
              {#if !user.self}<button onclick={() => toggle(user)} aria-expanded={opened === user.id} aria-label="{user.name} bearbeiten">Bearbeiten</button>{/if}
            </div>
            {#if opened === user.id}
              <div class="row">
                <button onclick={() => set(user, 'admin', !user.admin)} disabled={busy}>{user.admin ? 'Admin-Rechte entziehen' : 'Zum Admin machen'}</button>
                <button onclick={() => set(user, 'lock', !user.locked)} disabled={busy}>{user.locked ? 'Entsperren' : 'Sperren'}</button>
                <button onclick={() => logout(user)} disabled={busy || !user.devices}>Alle Geräte abmelden</button>
                <button onclick={() => reset(user)} disabled={busy}>Passwort zurücksetzen</button>
              </div>
              <form onsubmit={(event) => remove(event, user)}>
                <label>
                  Konto löschen
                  <input bind:value={confirm} autocomplete="off" autocapitalize="none" spellcheck="false" required placeholder={user.name} />
                  <small>Löscht auch alle Läufe von {user.name}, endgültig. Zum Bestätigen den Namen eingeben.</small>
                </label>
                <button disabled={busy}>Endgültig löschen</button>
              </form>
            {/if}
          </li>
        {/each}
      </ul>
    </section>
    <section class="panel">
      <h2>Neue Nutzer</h2>
      {#if data.passwordLogin}
        <p class="soft">Mit einem Einladungslink wählt die Person Name und Passwort selbst.</p>
        <button class="main start" onclick={invite} disabled={busy}>Einladungslink erstellen</button>
        {#if mail}
          <form onsubmit={inviteByMail}>
            <label>Oder Einladung per Mail schicken <input bind:value={email} type="email" placeholder="name@example.de" autocomplete="off" required maxlength="254" /></label>
            <button disabled={busy}>Einladung schicken</button>
          </form>
          {#if sent}<p class="done" role="status">{sent}</p>{/if}
        {/if}
        {#if data.invites.length}
          <ul>
            {#each data.invites as open (open.id)}
              <li class="line">
                <p class="soft">Offene Einladung von {open.createdBy}{open.email ? ` an ${open.email}` : ''}, gilt bis {time(open.expiresAt)}</p>
                <button onclick={() => revoke(open.id)} disabled={busy}>Zurückziehen</button>
              </li>
            {/each}
          </ul>
        {/if}
        <form onsubmit={create}>
          <label>
            Oder Konto selbst anlegen
            <input bind:value={name} placeholder="Name" autocomplete="off" autocapitalize="none" required minlength="2" maxlength="40" />
            <small>Das Passwort denkt sich der Server aus.</small>
          </label>
          <button disabled={busy}>Konto anlegen</button>
        </form>
      {:else}
        <p class="soft">Neue Nutzer kommen über {oidc}, weil die Anmeldung mit Passwort ausgeschaltet ist.</p>
      {/if}
    </section>
    {#if oidc}
      <section class="panel">
        <h2>Anmeldung mit Passwort</h2>
        <p class="soft">
          {#if !data.passwordLogin}Ausgeschaltet. Alle melden sich über {oidc} an.
          {:else if data.canDisablePasswords}Eingeschaltet. Ohne sie kommt nur noch herein, wer mit {oidc} verknüpft ist.
          {:else}Eingeschaltet. Zum Ausschalten musst du selbst über {oidc} angemeldet sein, damit du dich nicht aussperrst.{/if}
        </p>
        <button class="start" onclick={() => setPasswords(!data!.passwordLogin)} disabled={busy || (data.passwordLogin && !data.canDisablePasswords)}>
          {data.passwordLogin ? 'Ausschalten' : 'Einschalten'}
        </button>
      </section>
    {/if}
    <section class="panel">
      <h2>Protokoll</h2>
      {#if data.log.length}
        <ul>
          {#each data.log as entry, i (i)}<li><p>{entry.action}</p><p class="soft">{time(entry.at)} · {entry.actor}</p></li>{/each}
        </ul>
      {:else}
        <p class="soft">Noch keine Änderungen</p>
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
