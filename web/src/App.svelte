<script lang="ts">
  import { tr } from './lang'
  import Account from './Account.svelte'
  import Admin from './Admin.svelte'
  import { appRequest } from './appRequest'
  import { api, ApiError, message, type People as PeopleAnswer, type Status, type User } from './api'
  import ConnectApp from './ConnectApp.svelte'
  import ConfirmEmail from './ConfirmEmail.svelte'
  import LanguageChoice from './LanguageChoice.svelte'
  import Feed from './Feed.svelte'
  import History from './History.svelte'
  import Invite from './Invite.svelte'
  import Login from './Login.svelte'
  import MailRequest from './MailRequest.svelte'
  import People from './People.svelte'
  import PersonPage from './PersonPage.svelte'
  import Profile from './Profile.svelte'
  import ResetPassword from './ResetPassword.svelte'
  import { resetFilter } from './filter.svelte'
  import { follow, go, route } from './router.svelte'
  import RunPage from './RunPage.svelte'
  import { loader } from './session'
  import SeenRun from './SeenRun.svelte'
  import Setup from './Setup.svelte'
  import SharedRun from './SharedRun.svelte'
  import Statistics from './Statistics.svelte'
  import Trash from './Trash.svelte'

  let status = $state<Status>()
  /** Die App möchte sich anmelden. */
  let wanted = $state(appRequest())
  let user = $state<User | null>(null)
  let error = $state('')

  /** Gründe, mit denen der Server nach einer Anmeldung beim Anbieter zurückleitet, siehe OidcProblem. */
  const PROBLEMS: Record<string, string> = {
    denied: tr('Die Anmeldung wurde abgebrochen.', 'The sign-in was cancelled.'),
    expired: tr('Die Anmeldung hat zu lange gedauert oder wurde in einem anderen Browser begonnen. Bitte versuche es noch einmal.', 'The sign-in took too long or was started in another browser. Please try again.'),
    failed: tr('Die Anmeldung ist fehlgeschlagen. Den Grund findet der Admin im Log des Servers.', 'The sign-in failed. The admin will find the reason in the server log.'),
    locked: tr('Dieses Konto ist gesperrt.', 'This account is locked.'),
    'no-account': tr('Für dich gibt es hier noch kein Konto. Bitte wende dich an den Admin.', 'There is no account for you here yet. Please contact the admin.'),
    taken: tr('Diese Anmeldung gehört schon zu einem anderen Konto.', 'This sign-in already belongs to another account.'),
  }
  const problem = new URLSearchParams(location.search).get('error')
  let notice = $state(problem === null ? '' : (PROBLEMS[problem] ?? PROBLEMS.failed))
  if (problem !== null) history.replaceState(null, '', location.pathname)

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
    notice = ''
    if (ENTRY.includes(route.path)) go('/')
  }

  /** Seiten, auf denen man ein Konto anlegt oder wieder hineinkommt. */
  const ENTRY = ['/invite', '/reset-password', '/forgot-password', '/register']
  /** Ziele von Links aus Mails, die auch angemeldet gelten. */
  const fromMail = $derived(['/confirm-email', '/reset-password'].includes(route.path))
  const leave = () => {
    user = null
    resetFilter()
  }
  const request = loader(leave)
  const run = $derived(/^\/runs\/(\d+)$/.exec(route.path)?.[1])
  const person = $derived(/^\/friends\/(\d+)(?:\/runs\/(\d+))?$/.exec(route.path))
  /** Offene Anfragen zum Folgen. */
  let requests = $state(0)
  const signedIn = $derived(!!user)
  $effect(() => {
    requests = 0
    // Ohne diese Zahl geht es auch, Fehler melden die Seiten selbst.
    if (signedIn) void request(async () => void (requests = (await api<PeopleAnswer>('GET', '/people')).requests.length), () => {})
  })
  const links = [['/', tr('Verlauf', 'History')], ['/statistics', tr('Statistik', 'Statistics')], ['/feed', tr('Freunde', 'Friends')], ['/account', tr('Konto', 'Account')]]
  const current = (href: string) => (href === route.path || (href === '/' && (run || route.path === '/trash')) || (href === '/feed' && (person || route.path === '/friends')) || (href === '/account' && ['/admin', '/profile'].includes(route.path)) ? 'page' : undefined)

  /** Geteilter Lauf, auch ohne Konto sichtbar. */
  const shared = /^\/shared\/([^/]+)$/.exec(location.pathname)?.[1]
  if (!shared) load()
</script>

{#if shared}
  <SharedRun token={shared} />
{:else if user && wanted}
  <main class="entry">
    <p class="brand"><img src="/icon.svg" alt="" width="40" height="40" /> Lauftakt</p>
    <ConnectApp {user} request={wanted} load={request} onclose={() => ((wanted = null), go('/'))} />
  </main>
{:else if user && !fromMail}
  <header>
    <a class="brand" href="/" onclick={follow}><img src="/icon.svg" alt="" width="32" height="32" /> <span>Lauftakt</span></a>
    <nav>
      {#each links as [href, label] (href)}<a {href} onclick={follow} aria-current={current(href)}>{label}{#if href === '/feed' && requests}<span class="count" aria-label={requests === 1 ? tr('1 Anfrage', '1 request') : tr(`${requests} Anfragen`, `${requests} requests`)}>{requests}</span>{/if}</a>{/each}
    </nav>
  </header>
  {#if notice}<p class="notice error" role="alert">{notice}</p>{/if}
  {#if run}
    {#key run}<RunPage id={run} timezone={user.timezone} load={request} back={route.previous === '/feed' ? { href: '/feed', label: '← Feed' } : undefined} />{/key}
  {:else if route.path === '/statistics'}
    <Statistics timezone={user.timezone} load={request} />
  {:else if person?.[2]}
    {#key route.path}<SeenRun person={person[1]} id={person[2]} load={request} />{/key}
  {:else if person}
    {#key route.path}<PersonPage id={person[1]} load={request} />{/key}
  {:else if route.path === '/friends'}
    <People load={request} {requests} onrequests={(count) => (requests = count)} />
  {:else if route.path === '/feed'}
    <Feed {user} {requests} load={request} />
  {:else if route.path === '/trash'}
    <Trash timezone={user.timezone} load={request} />
  {:else if route.path === '/account'}
    <Account {user} version={status?.version ?? ''} oidc={status?.oidc ?? null} passwordLogin={status?.passwordLogin ?? true} mail={status?.mail ?? false} onleave={leave} load={request} />
  {:else if route.path === '/profile'}
    <Profile {user} load={request} onchange={(changed) => (user = changed)} />
  {:else if route.path === '/admin' && user.admin}
    <Admin timezone={user.timezone} version={status?.version ?? ''} oidc={status?.oidc ?? null} mail={status?.mail ?? false} load={request} />
  {:else}
    <History timezone={user.timezone} load={request} />
  {/if}
{:else}
  <main class="entry">
    <p class="brand"><img src="/icon.svg" alt="" width="40" height="40" /> Lauftakt</p>
    {#if notice}<p class="error" role="alert">{notice}</p>{/if}
    {#if wanted}<p class="soft">{tr(`Melde dich an, um die App auf ${wanted.device} zu verbinden.`, `Sign in to connect the app on ${wanted.device}.`)}</p>{/if}
    {#if error}
      <div class="panel">
        <p class="error" role="alert">{error}</p>
        <button onclick={load}>{tr('Erneut versuchen', 'Try again')}</button>
      </div>
    {:else if status?.setupNeeded}
      <Setup onenter={enter} />
    {:else if status && route.path === '/confirm-email'}
      <ConfirmEmail />
    {:else if status && route.path === '/reset-password'}
      <ResetPassword onenter={enter} />
    {:else if status?.mail && route.path === '/forgot-password'}
      <MailRequest purpose="password" />
    {:else if status?.registration && route.path === '/register'}
      {#if status.mail}<MailRequest purpose="account" />{:else}<Invite open onenter={enter} />{/if}
    {:else if status && route.path === '/invite'}
      <Invite onenter={enter} />
    {:else if status}
      <Login {status} onenter={enter} />
    {/if}
    <LanguageChoice small />
  </main>
{/if}

<style>
  header { display: flex; justify-content: space-between; align-items: center; gap: 12px; max-width: 1120px; margin: 0 auto; padding: 12px 16px; }
  nav { display: flex; gap: 4px; }
  nav a { display: flex; align-items: center; min-height: 44px; padding: 0 14px; border-radius: 22px; color: var(--soft); text-decoration: none; font-weight: 600; }
  nav a[aria-current] { background: var(--field); color: var(--ink); }
  .count { margin-left: 6px; padding: 0 7px; border-radius: 10px; background: var(--accent); color: var(--on-accent); font-size: 13px; line-height: 20px; }
  .brand { display: flex; align-items: center; gap: 12px; color: inherit; font-size: 20px; font-weight: 700; text-decoration: none; }
  .notice { max-width: 1120px; margin: 0 auto; padding: 0 16px; }
  .entry { max-width: 432px; padding-top: clamp(32px, 12vh, 120px); }
  @media (max-width: 480px) {
    header .brand span { display: none; }
    nav { gap: 0; }
    nav a { position: relative; padding: 0 10px; font-size: 15px; }
    .count { position: absolute; top: 0; right: 0; }
  }
</style>
