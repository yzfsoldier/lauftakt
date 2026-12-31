<script lang="ts">
  import { api, type User } from './api'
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
    <h1>Weiter in der App</h1>
    <p class="soft">Öffnet sich die App nicht von selbst, tippe hier. Der Link gilt fünf Minuten.</p>
    <a class="open" href={link}>Lauftakt öffnen</a>
    <button onclick={onclose}>Hier zum Verlauf</button>
  {:else}
    <h1>App verbinden?</h1>
    <p>Die Lauftakt-App auf <strong>{request.device}</strong> möchte sich als <strong>{user.name}</strong> anmelden und deine Läufe und Bewertungen abgleichen.</p>
    <p class="soft">Stimme nur zu, wenn du die Anmeldung gerade selbst in der App begonnen hast. Abmelden kannst du sie später unter „Konto“.</p>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <button class="main" onclick={connect} disabled={busy}>Verbinden</button>
    <button onclick={cancel} disabled={busy}>Abbrechen</button>
  {/if}
</div>

<style>
  .open { display: flex; align-items: center; justify-content: center; min-height: 48px; border-radius: 24px; background: var(--accent); color: var(--on-accent); font-weight: 600; text-decoration: none; }
</style>
