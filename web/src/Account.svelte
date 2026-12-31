<script lang="ts">
  import { api, ApiError, message, type Device, type User } from './api'

  let { user, version, onleave }: { user: User; version: string; onleave: () => void } = $props()
  let devices = $state<Device[]>([])
  let current = $state('')
  let next = $state('')
  let changed = $state(false)
  let passwordError = $state('')
  let error = $state('')
  let busy = $state(false)

  const time = new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeStyle: 'short' })

  /** Endet die Sitzung, etwa weil sie auf einem anderen Gerät beendet wurde, geht es zurück zur Anmeldung. */
  async function run(action: () => Promise<void>, fail: (text: string) => void) {
    busy = true
    try {
      await action()
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onleave()
      else fail(message(e))
    } finally {
      busy = false
    }
  }

  const load = async () => {
    devices = await api<Device[]>('GET', '/me/devices')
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

  run(load, (text) => (error = text))
</script>

<header>
  <p class="brand"><img src="/icon.svg" alt="" width="32" height="32" /> Lauftakt</p>
  <button onclick={leave} disabled={busy}>Abmelden</button>
</header>
<main>
  <div>
    <h1>Hallo {user.name}</h1>
    <p class="soft">{user.admin ? 'Admin' : 'Nutzer'} · Zeitzone {user.timezone} · Server {version}</p>
  </div>
  <section class="panel">
    <h2>Läufe</h2>
    <p class="soft">Der Server ist bereit. Deine Läufe kommen mit der nächsten Version dazu.</p>
  </section>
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
</main>

<style>
  header { display: flex; justify-content: space-between; align-items: center; max-width: 720px; margin: 0 auto; padding: 16px; }
  main { display: grid; gap: 24px; max-width: 720px; margin: 0 auto; padding: 24px 16px 48px; }
  .brand { display: flex; align-items: center; gap: 10px; font-size: 18px; font-weight: 700; }
  li { display: flex; justify-content: space-between; align-items: center; gap: 16px; padding: 12px 0; border-top: 1px solid var(--line); }
  li:first-child { padding-top: 0; border-top: 0; }
  li:last-child { padding-bottom: 0; }
  form { max-width: 400px; }
</style>
