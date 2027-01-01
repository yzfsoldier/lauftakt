<script lang="ts">
  import { tr } from './lang'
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
  <h2>{tr('Konto löschen', 'Delete account')}</h2>
  {#if asking}
    <p>
      {tr('Dein Konto und alle deine Läufe auf diesem Server werden sofort gelöscht, ohne Papierkorb. Exportiere sie vorher, wenn du sie behalten willst. Läufe auf deinem Handy bleiben dort.', 'Your account and all your runs on this server are deleted at once, without a trash. Export them first if you want to keep them. Runs on your phone stay there.')}
    </p>
    <p class="soft">{tr('In Sicherungen des Servers können deine Daten noch eine Weile enthalten sein.', 'Backups of the server may still contain your data for a while.')}</p>
    <a class="button" href="/api/runs/export" download>{tr('Läufe exportieren', 'Export runs')}</a>
    <form onsubmit={remove}>
      {#if hasPassword}
        <input type="text" name="username" autocomplete="username" value={user.name} hidden readonly />
        <label>{tr('Passwort zur Bestätigung', 'Password to confirm')} <input bind:value={confirmation} type="password" autocomplete="current-password" required /></label>
      {:else}
        <label>{tr(`Zur Bestätigung deinen Benutzernamen „${user.name}“ eingeben`, `Enter your username “${user.name}” to confirm`)} <input bind:value={confirmation} autocomplete="off" autocapitalize="none" required /></label>
      {/if}
      {#if error}<p class="error" role="alert">{error}</p>{/if}
      <div>
        <button class="main" disabled={busy}>{tr('Endgültig löschen', 'Delete permanently')}</button>
        <button type="button" onclick={cancel} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
      </div>
    </form>
  {:else}
    <p class="soft">{tr('Löscht dein Konto mit allen Läufen von diesem Server.', 'Deletes your account with all its runs from this server.')}</p>
    <button onclick={() => (asking = true)}>{tr('Konto löschen', 'Delete account')}</button>
  {/if}
</section>

<style>
  .panel { justify-items: start; }
  form { width: 100%; max-width: 400px; }
  form div { display: flex; flex-wrap: wrap; gap: 8px; }
</style>
