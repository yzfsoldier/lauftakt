<script lang="ts">
  import Account from './Account.svelte'
  import { api, ApiError, message, type Status, type User } from './api'
  import History from './History.svelte'
  import Login from './Login.svelte'
  import { follow, route } from './router.svelte'
  import RunPage from './RunPage.svelte'
  import { loader } from './session'
  import Setup from './Setup.svelte'
  import Statistics from './Statistics.svelte'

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

  const leave = () => (user = null)
  const request = loader(leave)
  const run = $derived(/^\/laeufe\/(\d+)$/.exec(route.path)?.[1])
  const links = [['/', 'Verlauf'], ['/statistik', 'Statistik'], ['/konto', 'Konto']]
  const current = (href: string) => (href === route.path || (href === '/' && run) ? 'page' : undefined)

  load()
</script>

{#if user}
  <header>
    <a class="brand" href="/" onclick={follow}><img src="/icon.svg" alt="" width="32" height="32" /> <span>Lauftakt</span></a>
    <nav>
      {#each links as [href, label] (href)}<a {href} onclick={follow} aria-current={current(href)}>{label}</a>{/each}
    </nav>
  </header>
  {#if run}
    {#key run}<RunPage id={run} timezone={user.timezone} load={request} />{/key}
  {:else if route.path === '/statistik'}
    <Statistics load={request} />
  {:else if route.path === '/konto'}
    <Account {user} version={status?.version ?? ''} onleave={leave} load={request} />
  {:else}
    <History timezone={user.timezone} load={request} />
  {/if}
{:else}
  <main class="entry">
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
  header { display: flex; justify-content: space-between; align-items: center; gap: 12px; max-width: 1120px; margin: 0 auto; padding: 12px 16px; }
  nav { display: flex; gap: 4px; }
  nav a { display: flex; align-items: center; min-height: 44px; padding: 0 14px; border-radius: 22px; color: var(--soft); text-decoration: none; font-weight: 600; }
  nav a[aria-current] { background: var(--field); color: var(--ink); }
  .brand { display: flex; align-items: center; gap: 12px; color: inherit; font-size: 20px; font-weight: 700; text-decoration: none; }
  .entry { max-width: 432px; padding-top: clamp(32px, 12vh, 120px); }
  @media (max-width: 480px) {
    header .brand span { display: none; }
    nav a { padding: 0 12px; }
  }
</style>
