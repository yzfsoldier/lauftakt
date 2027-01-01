<script lang="ts">
  import { tr } from './lang'
  import { api, type User } from './api'
  import NameFields from './NameFields.svelte'
  import type { Load } from './session'

  let { user, load, onchange }: { user: User; load: Load; onchange: (user: User) => void } = $props()
  // svelte-ignore state_referenced_locally
  let first = $state(user.firstName)
  // svelte-ignore state_referenced_locally
  let last = $state(user.lastName)
  let busy = $state(false)
  let error = $state('')
  let done = $state(false)
  const same = $derived(first.trim() === user.firstName && last.trim() === user.lastName)

  async function save(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    done = false
    await load(async () => {
      const changed = await api<User>('POST', '/me/name', { firstName: first, lastName: last })
      first = changed.firstName
      last = changed.lastName
      onchange(changed)
      done = true
    }, (text) => (error = text))
    busy = false
  }
</script>

<section class="panel">
  <h2>{tr('Dein Name', 'Your name')}</h2>
  <p class="soft">{tr(`Im Web und in der App steht dein Vorname. Ohne ihn erscheint der Benutzername „${user.name}“, mit dem du dich weiterhin anmeldest.`, `Your first name is shown on the web and in the app. Without it, your username “${user.name}” appears, which you still use to sign in.`)}</p>
  <form onsubmit={save}>
    <NameFields bind:first bind:last />
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    {#if done && same}<p class="done" role="status">{tr('Der Name ist gespeichert.', 'The name has been saved.')}</p>{/if}
    <button disabled={busy || same}>{tr('Namen speichern', 'Save name')}</button>
  </form>
</section>

<style>
  form { max-width: 400px; }
</style>
