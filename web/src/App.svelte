<script lang="ts">
  import Account from './Account.svelte'
  import { api, ApiError, message, type Status, type User } from './api'
  import Login from './Login.svelte'
  import Setup from './Setup.svelte'

  let status = $state<Status>()
  let user = $state<User | null>(null)
  let error = $state('')

  async function load() {
    error = ''
    try {
      const found = await api<Status>('GET', '/status')
      if (!found.setupNeeded) {
        try {
          user = await api<User>('GET', '/me')
        } catch (e) {
          if (!(e instanceof ApiError && e.status === 401)) throw e
        }
      }
      status = found
    } catch (e) {
      error = message(e)
    }
  }

  function enter(entered: User) {
    user = entered
    if (status) status.setupNeeded = false
  }

  load()
</script>

{#if user}
  <Account {user} version={status?.version ?? ''} onleave={() => (user = null)} />
{:else}
  <main>
    <p class="brand"><img src="/icon.svg" alt="" width="40" height="40" /> Lauftakt</p>
    {#if error}
      <div class="panel">
        <p class="error" role="alert">{error}</p>
        <button onclick={load}>Erneut versuchen</button>
      </div>
    {:else if status?.setupNeeded}
      <Setup onenter={enter} />
    {:else if status}
      <Login onenter={enter} />
    {/if}
  </main>
{/if}

<style>
  main { display: grid; gap: 24px; width: min(100%, 432px); margin: 0 auto; padding: clamp(32px, 12vh, 120px) 16px 48px; }
  .brand { display: flex; align-items: center; gap: 12px; font-size: 22px; font-weight: 700; }
</style>
