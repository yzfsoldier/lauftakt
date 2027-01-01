<script lang="ts">
  import { tr } from './lang'
  import { api, type User, shown } from './api'
  import { forgetAppRequest, type AppRequest } from './appRequest'
  import type { Load } from './session'

  let { user, request, load, onclose }: { user: User; request: AppRequest; load: Load; onclose: () => void } = $props()
  let link = $state('')
  let error = $state('')
  let busy = $state(false)

  async function connect() {
    busy = true
    error = ''
    await load(async () => {
      const { code } = await api<{ code: string }>('POST', '/app/code', { challenge: request.challenge, device: request.device })
      forgetAppRequest()
      link = `lauftakt://anmeldung?${new URLSearchParams({ code, state: request.state })}`
      location.assign(link)
    }, (text) => (error = text))
    busy = false
  }

  function cancel() {
    forgetAppRequest()
    onclose()
  }
</script>

<div class="panel">
  {#if link}
    <h1>{tr('Weiter in der App', 'Continue in the app')}</h1>
    <p class="soft">{tr('Öffnet sich die App nicht von selbst, tippe hier. Der Link gilt fünf Minuten.', 'If the app does not open by itself, tap here. The link works for five minutes.')}</p>
    <a class="open" href={link}>{tr('Lauftakt öffnen', 'Open Lauftakt')}</a>
    <button onclick={onclose}>{tr('Hier zum Verlauf', 'Go to the history here')}</button>
  {:else}
    <h1>{tr('App verbinden?', 'Connect the app?')}</h1>
    <p>{tr('Die Lauftakt-App auf', 'The Lauftakt app on')} <strong>{request.device}</strong> {tr('möchte sich als', 'wants to sign in as')} <strong>{shown(user)}</strong> {tr('anmelden und deine Läufe und Bewertungen abgleichen.', 'and sync your runs and ratings.')}</p>
    <p class="soft">{tr('Stimme nur zu, wenn du die Anmeldung gerade selbst in der App begonnen hast. Abmelden kannst du sie später unter „Konto“.', 'Only agree if you have just started the sign-in in the app yourself. You can sign it out later under “Account”.')}</p>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <button class="main" onclick={connect} disabled={busy}>{tr('Verbinden', 'Connect')}</button>
    <button onclick={cancel} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
  {/if}
</div>

<style>
  .open { display: flex; align-items: center; justify-content: center; min-height: 48px; border-radius: 24px; background: var(--accent); color: var(--on-accent); font-weight: 600; text-decoration: none; }
</style>
