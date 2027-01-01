<script lang="ts">
  import { tr } from './lang'
  import { api, type User } from './api'
  import type { Load } from './session'

  let { user, load, onchange }: { user: User; load: Load; onchange: (user: User) => void } = $props()
  /** Wie Bio.MAX in handy/kern. */
  const MAX = 150
  // svelte-ignore state_referenced_locally
  let bio = $state(user.bio)
  let busy = $state(false)
  let error = $state('')
  let done = $state(false)
  const same = $derived(bio.trim() === user.bio)

  async function save(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    done = false
    await load(async () => {
      const changed = await api<User>('POST', '/me/bio', { bio })
      bio = changed.bio
      onchange(changed)
      done = true
    }, (text) => (error = text))
    busy = false
  }
</script>

<section class="panel">
  <h2>{tr('Bio', 'Bio')}</h2>
  <p class="soft">{tr('Ein paar Worte über dich. Wer sie lesen kann, stellst du unter „Privatsphäre“ ein.', 'A few words about you. You choose who can read them under “Privacy”.')}</p>
  <form onsubmit={save}>
    <label>{tr('Über dich', 'About you')} <textarea bind:value={bio} rows="4" maxlength={MAX}></textarea><small>{bio.length} / {MAX}</small></label>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    {#if done && same}<p class="done" role="status">{tr('Die Bio ist gespeichert.', 'The bio has been saved.')}</p>{/if}
    <button disabled={busy || same}>{tr('Bio speichern', 'Save bio')}</button>
  </form>
</section>

<style>
  form { max-width: 400px; }
</style>
