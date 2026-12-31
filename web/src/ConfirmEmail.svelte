<script lang="ts">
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
  <h1>E-Mail-Adresse bestätigen</h1>
  {#if done}<p class="done" role="status">Die Adresse gehört jetzt zu deinem Konto.</p>
  {:else}<button class="main" onclick={confirm} disabled={busy}>Bestätigen</button>{/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <a href="/konto" onclick={follow}>Zum Konto</a>
</section>
