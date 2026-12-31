<script lang="ts">
  import { api, type Device, type User } from './api'
  import type { Load } from './session'

  let { user, version, onleave, load: request }: { user: User; version: string; onleave: () => void; load: Load } = $props()
  let devices = $state<Device[]>([])
  let current = $state('')
  let next = $state('')
  let changed = $state(false)
  let passwordError = $state('')
  let error = $state('')
  let busy = $state(false)

  const time = new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeStyle: 'short' })

  async function run(action: () => Promise<void>, fail: (text: string) => void) {
    busy = true
    await request(action, fail)
    busy = false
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

<main>
  <div class="head">
    <div>
      <h1>{user.name}</h1>
      <p class="soft">{user.admin ? 'Admin' : 'Nutzer'} · Zeitzone {user.timezone} · Server {version}</p>
    </div>
    <button onclick={leave} disabled={busy}>Abmelden</button>
  </div>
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
  .head { display: flex; justify-content: space-between; align-items: center; gap: 16px; }
  li { display: flex; justify-content: space-between; align-items: center; gap: 16px; padding: 12px 0; border-top: 1px solid var(--line); }
  li:first-child { padding-top: 0; border-top: 0; }
  li:last-child { padding-bottom: 0; }
  form { max-width: 400px; }
</style>
