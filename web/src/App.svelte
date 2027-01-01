<script lang="ts">
  import { tr } from './lang'
  import Account from './Account.svelte'
  import Admin from './Admin.svelte'
  import { appRequest } from './appRequest'
  import { api, ApiError, message, type Status, type User } from './api'
  import ConnectApp from './ConnectApp.svelte'
  import ConfirmEmail from './ConfirmEmail.svelte'
  import LanguageChoice from './LanguageChoice.svelte'
  import History from './History.svelte'
  import Invite from './Invite.svelte'
  import Login from './Login.svelte'
  import MailRequest from './MailRequest.svelte'
  import Profile from './Profile.svelte'
  import ResetPassword from './ResetPassword.svelte'
  import { resetFilter } from './filter.svelte'
  import { follow, go, route } from './router.svelte'
  import RunPage from './RunPage.svelte'
  import { loader } from './session'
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
    abgelehnt: tr('Die Anmeldung wurde abgebrochen.', 'The sign-in was cancelled.'),
    abgelaufen: tr('Die Anmeldung hat zu lange gedauert oder wurde in einem anderen Browser begonnen. Bitte versuche es noch einmal.', 'The sign-in took too long or was started in another browser. Please try again.'),
    fehlgeschlagen: tr('Die Anmeldung ist fehlgeschlagen. Den Grund findet der Admin im Log des Servers.', 'The sign-in failed. The admin will find the reason in the server log.'),
    gesperrt: tr('Dieses Konto ist gesperrt.', 'This account is locked.'),
    'kein-konto': tr('Für dich gibt es hier noch kein Konto. Bitte wende dich an den Admin.', 'There is no account for you here yet. Please contact the admin.'),
    vergeben: tr('Diese Anmeldung gehört schon zu einem anderen Konto.', 'This sign-in already belongs to another account.'),
  }
  const problem = new URLSearchParams(location.search).get('fehler')
  let notice = $state(problem === null ? '' : (PROBLEMS[problem] ?? PROBLEMS.fehlgeschlagen))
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
  const ENTRY = ['/einladung', '/passwort', '/passwort-vergessen', '/registrieren']
  /** Ziele von Links aus Mails, die auch angemeldet gelten. */
  const fromMail = $derived(['/bestaetigen', '/passwort'].includes(route.path))
  const leave = () => {
    user = null
    resetFilter()
  }
  const request = loader(leave)
  const run = $derived(/^\/laeufe\/(\d+)$/.exec(route.path)?.[1])
  const links = [['/', tr('Verlauf', 'History')], ['/statistik', tr('Statistik', 'Statistics')], ['/konto', tr('Konto', 'Account')]]
  const current = (href: string) => (href === route.path || (href === '/' && (run || route.path === '/papierkorb')) || (href === '/konto' && ['/verwaltung', '/profil'].includes(route.path)) ? 'page' : undefined)

  /** Geteilter Lauf, auch ohne Konto sichtbar. */
  const shared = /^\/geteilt\/([^/]+)$/.exec(location.pathname)?.[1]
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
      {#each links as [href, label] (href)}<a {href} onclick={follow} aria-current={current(href)}>{label}</a>{/each}
    </nav>
  </header>
  {#if notice}<p class="notice error" role="alert">{notice}</p>{/if}
  {#if run}
    {#key run}<RunPage id={run} timezone={user.timezone} load={request} />{/key}
  {:else if route.path === '/statistik'}
    <Statistics load={request} />
  {:else if route.path === '/papierkorb'}
    <Trash timezone={user.timezone} load={request} />
  {:else if route.path === '/konto'}
    <Account {user} version={status?.version ?? ''} oidc={status?.oidc ?? null} passwordLogin={status?.passwordLogin ?? true} mail={status?.mail ?? false} onleave={leave} onchange={(changed) => (user = changed)} load={request} />
  {:else if route.path === '/profil'}
    <Profile {user} load={request} onchange={(changed) => (user = changed)} />
  {:else if route.path === '/verwaltung' && user.admin}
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
    {:else if status && route.path === '/bestaetigen'}
      <ConfirmEmail />
    {:else if status && route.path === '/passwort'}
      <ResetPassword onenter={enter} />
    {:else if status?.mail && route.path === '/passwort-vergessen'}
      <MailRequest purpose="password" />
    {:else if status?.registration && route.path === '/registrieren'}
      {#if status.mail}<MailRequest purpose="account" />{:else}<Invite open onenter={enter} />{/if}
    {:else if status && route.path === '/einladung'}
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
  .brand { display: flex; align-items: center; gap: 12px; color: inherit; font-size: 20px; font-weight: 700; text-decoration: none; }
  .notice { max-width: 1120px; margin: 0 auto; padding: 0 16px; }
  .entry { max-width: 432px; padding-top: clamp(32px, 12vh, 120px); }
  @media (max-width: 480px) {
    header .brand span { display: none; }
    nav a { padding: 0 12px; }
  }
</style>
