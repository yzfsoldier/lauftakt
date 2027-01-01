<script lang="ts">
  import { tr } from './lang'
  import { onMount, type Snippet } from 'svelte'
  import { api, type People, type Person } from './api'
  import Avatar from './Avatar.svelte'
  import FollowButton from './FollowButton.svelte'
  import FriendsTabs from './FriendsTabs.svelte'
  import { follow } from './router.svelte'
  import type { Load } from './session'

  let { load, requests, onrequests }: { load: Load; requests: number; /** Zahl der offenen Anfragen, für die Navigation. */ onrequests: (count: number) => void } = $props()
  let people = $state.raw<People>()
  let text = $state('')
  let hits = $state.raw<Person[]>()
  let error = $state('')
  let busy = $state(false)
  const fail = (reason: string) => (error = reason)

  const fetchPeople = async () => {
    people = await api<People>('GET', '/people')
    onrequests(people.requests.length)
  }
  onMount(() => void load(fetchPeople, fail))

  const find = async () => {
    const wanted = text
    const found = wanted.trim().length < 2 ? undefined : await api<Person[]>('GET', `/people/search?text=${encodeURIComponent(wanted.trim())}`)
    // Eine ältere Antwort darf die neuere nicht ersetzen.
    if (wanted === text) hits = found
  }
  async function change(method: 'POST' | 'DELETE', person: Person, what: 'follow' | 'follower') {
    busy = true
    error = ''
    await load(async () => {
      await api<Person>(method, `/people/${person.id}/${what}`)
      await Promise.all([fetchPeople(), find()])
    }, fail)
    busy = false
  }
  const toggle = (person: Person) => change(person.following || person.requested ? 'DELETE' : 'POST', person, 'follow')
</script>

{#snippet list(items: Person[], buttons: Snippet<[Person]>)}
  <ul>
    {#each items as person (person.id)}
      <li>
        <a href="/friends/{person.id}" onclick={follow}><Avatar {person} /><span><b>{person.name}</b> <span class="soft">@{person.username}</span></span></a>
        <div>{@render buttons(person)}</div>
      </li>
    {/each}
  </ul>
{/snippet}
{#snippet following(person: Person)}<FollowButton {person} {busy} onclick={() => toggle(person)} />{/snippet}
{#snippet asking(person: Person)}
  <button class="main" onclick={() => change('POST', person, 'follower')} disabled={busy}>{tr('Annehmen', 'Accept')}</button>
  <button onclick={() => change('DELETE', person, 'follower')} disabled={busy}>{tr('Ablehnen', 'Decline')}</button>
{/snippet}
{#snippet follower(person: Person)}<button onclick={() => change('DELETE', person, 'follower')} disabled={busy}>{tr('Entfernen', 'Remove')}</button>{/snippet}

<main>
  <FriendsTabs at="/friends" {requests} />
  <h1>{tr('Freunde', 'Friends')}</h1>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if people?.requests.length}
    <section class="panel">
      <h2>{tr('Möchten dir folgen', 'Want to follow you')}</h2>
      {@render list(people.requests, asking)}
    </section>
  {/if}
  <section class="panel">
    <h2>{tr('Freunde finden', 'Find friends')}</h2>
    <label>{tr('Vorname oder Benutzername', 'First name or username')} <input type="search" bind:value={text} oninput={() => load(find, fail)} autocomplete="off" autocapitalize="off" /></label>
    {#if hits?.length}{@render list(hits, following)}{:else if hits}<p class="soft">{tr('Niemanden gefunden.', 'Nobody found.')}</p>{/if}
  </section>
  {#if people}
    <section class="panel">
      <h2>{tr('Du folgst', 'You follow')}</h2>
      {#if people.following.length}{@render list(people.following, following)}{:else}<p class="soft">{tr('Noch niemandem.', 'Nobody yet.')}</p>{/if}
    </section>
    <section class="panel">
      <h2>{tr('Deine Follower', 'Your followers')}</h2>
      {#if people.followers.length}{@render list(people.followers, follower)}{:else}<p class="soft">{tr('Noch keine.', 'None yet.')}</p>{/if}
    </section>
  {/if}
  <p class="soft">{tr('Wer deine Läufe sehen darf, stellst du im', 'You choose who can see your runs in your')} <a href="/profile" onclick={follow}>{tr('Profil', 'profile')}</a>{tr(' ein.', '.')}</p>
</main>

<style>
  label { max-width: 400px; }
  li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px 16px; }
  li + li { margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--line); }
  li a { display: flex; align-items: center; gap: 12px; min-width: 0; color: inherit; text-decoration: none; overflow-wrap: anywhere; }
  li a > span { display: grid; min-width: 0; }
  li a:hover b { text-decoration: underline; }
  li div { display: flex; flex-wrap: wrap; gap: 8px; }
</style>
