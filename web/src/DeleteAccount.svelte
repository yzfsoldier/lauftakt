<script lang="ts">
  import { api, type User } from './api'
  import type { Load } from './session'

  let { user, hasPassword, load, onleave }: { user: User; hasPassword: boolean; load: Load; onleave: () => void } = $props()
  let asking = $state(false)
  let confirmation = $state('')
  let busy = $state(false)
  let error = $state('')

  async function remove(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    await load(async () => {
      await api('POST', '/me/delete', { confirmation })
      onleave()
    }, (text) => (error = text))
    busy = false
  }

  function cancel() {
    asking = false
    confirmation = error = ''
  }
</script>

<section class="panel">
  <h2>Konto löschen</h2>
  {#if asking}
    <p>
      Dein Konto und alle deine Läufe auf diesem Server werden sofort gelöscht, ohne Papierkorb. Exportiere sie vorher, wenn du sie behalten willst.
      Läufe auf deinem Handy bleiben dort.
    </p>
    <p class="soft">In Sicherungen des Servers können deine Daten noch eine Weile enthalten sein.</p>
    <a class="button" href="/api/runs/export" download>Läufe exportieren</a>
    <form onsubmit={remove}>
      {#if hasPassword}
        <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
        <label>Passwort zur Bestätigung <input bind:value={confirmation} type="password" autocomplete="current-password" required /></label>
      {:else}
        <label>Zur Bestätigung „{user.name}“ eingeben <input bind:value={confirmation} autocomplete="off" autocapitalize="none" required /></label>
      {/if}
      {#if error}<p class="error" role="alert">{error}</p>{/if}
      <div>
        <button class="main" disabled={busy}>Endgültig löschen</button>
        <button type="button" onclick={cancel} disabled={busy}>Abbrechen</button>
      </div>
    </form>
  {:else}
    <p class="soft">Löscht dein Konto mit allen Läufen von diesem Server.</p>
    <button onclick={() => (asking = true)}>Konto löschen</button>
  {/if}
</section>

<style>
  .panel { justify-items: start; }
  form { width: 100%; max-width: 400px; }
  form div { display: flex; flex-wrap: wrap; gap: 8px; }
</style>
