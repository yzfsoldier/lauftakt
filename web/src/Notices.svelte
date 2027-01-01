<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type Notice, type Notices } from './api'
  import type { Load } from './session'

  // Dasselbe wie in der App in NoticeSettings.kt. Jede Auswahl gilt sofort.
  let { load }: { load: Load } = $props()
  let notices = $state.raw<Notices>()
  let busy = $state(false)
  let error = $state('')
  // Zählt hoch, damit die Auswahl nach einem Fehler wieder den gespeicherten Stand zeigt.
  let round = $state(0)
  const fail = (text: string) => (error = text)
  onMount(() => void load(async () => void (notices = await api<Notices>('GET', '/me/notices')), fail))

  const BLOCKED = {
    server: tr('Dieser Server kann keine E-Mails verschicken', 'This server cannot send emails'),
    address: tr('Hinterlege dafür zuerst unter „Konto“ eine E-Mail-Adresse', 'First add an email address under “Account”'),
    password: tr('Zu deinem Konto gehört keine E-Mail-Adresse', 'Your account has no email address'),
  }
  const choices = $derived<[Notice, string, string, boolean][]>(notices ? [
    ['off', tr('Aus', 'Off'), tr('Anfragen siehst du nur unter „Freunde“', 'You only see requests under “Friends”'), false],
    ['app', tr('App-Benachrichtigung', 'App notification'), tr('Auf dem Handy, auf dem du in der App angemeldet bist', 'On the phone where you are signed in to the app'), false],
    ['email', tr('E-Mail', 'Email'), notices.blocked ? BLOCKED[notices.blocked] : tr(`An ${notices.address}`, `To ${notices.address}`), !!notices.blocked],
    ['both', tr('App und E-Mail', 'App and email'), notices.blocked ? BLOCKED[notices.blocked] : tr('Beides zugleich', 'Both at once'), !!notices.blocked],
  ] : [])

  async function save(follow: Notice) {
    busy = true
    error = ''
    await load(async () => void (notices = await api<Notices>('POST', '/me/notices', { follow })), fail)
    busy = false
    round++
  }
</script>

<section class="panel">
  <h2>{tr('Benachrichtigungen', 'Notifications')}</h2>
  {#key round}
    <fieldset disabled={busy}>
      <legend>{tr('Bei Freundschaftsanfragen', 'For friend requests')}</legend>
      {#each choices as [key, title, hint, blocked] (key)}
        <label><input type="radio" name="follow-notice" checked={notices?.follow === key} disabled={blocked} onchange={() => save(key)} /><span>{title}<small>{hint}</small></span></label>
      {/each}
    </fieldset>
  {/key}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
</section>

<style>
  fieldset { display: grid; gap: 12px; margin: 0; padding: 0; border: 0; }
  legend { margin-bottom: 12px; padding: 0; font-weight: 600; }
  label { display: flex; align-items: center; gap: 12px; cursor: pointer; }
  label:has(input:disabled) { cursor: default; }
  input { flex: none; width: 20px; height: 20px; min-height: 0; margin: 0; padding: 0; accent-color: var(--accent); }
  small { display: block; }
</style>
