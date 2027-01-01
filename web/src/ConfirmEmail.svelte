<script lang="ts">
  import { tr } from './lang'
  import { api, message } from './api'
  import { follow } from './router.svelte'

  const token = location.hash.slice(1)
  let done = $state(false)
  let error = $state('')
  let busy = $state(false)

  // Erst auf Knopfdruck: Manche Mailprogramme öffnen Links schon beim Prüfen.
  async function confirm() {
    busy = true
    error = ''
    try {
      await api('POST', '/email/confirm', { token })
      done = true
    } catch (e) {
      error = message(e)
    } finally {
      busy = false
    }
  }
</script>

<section class="panel">
  <h1>{tr('E-Mail-Adresse bestätigen', 'Confirm email address')}</h1>
  {#if done}<p class="done" role="status">{tr('Die Adresse gehört jetzt zu deinem Konto.', 'The address now belongs to your account.')}</p>
  {:else}<button class="main" onclick={confirm} disabled={busy}>{tr('Bestätigen', 'Confirm')}</button>{/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <a href="/account" onclick={follow}>{tr('Zum Konto', 'To your account')}</a>
</section>
