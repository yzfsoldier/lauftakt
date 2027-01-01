<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type Feed, type FeedEntry, type MapSource, type User } from './api'
  import Avatar from './Avatar.svelte'
  import FriendsTabs from './FriendsTabs.svelte'
  import { follow } from './router.svelte'
  import RunItem from './RunItem.svelte'
  import type { Load } from './session'

  let { user, requests, load }: { user: User; requests: number; load: Load } = $props()
  let entries = $state.raw<FeedEntry[]>()
  let next = $state<number | null>(null)
  let source = $state.raw<MapSource | null>()
  let error = $state('')
  let busy = $state(false)

  const fetchPage = async (before: number | null) => {
    const page = await api<Feed>('GET', before === null ? '/feed' : `/feed?before=${before}`)
    entries = [...(before === null ? [] : (entries ?? [])), ...page.entries]
    next = page.next
  }
  onMount(() => void load(async () => {
    const map = api<{ source: MapSource | null }>('GET', '/map')
    await Promise.all([fetchPage(null), map.then((m) => (source = m.source))])
  }, (text) => (error = text)))

  async function more() {
    busy = true
    error = ''
    await load(() => fetchPage(next), (text) => (error = text))
    busy = false
  }
</script>

<main>
  <FriendsTabs at="/feed" {requests} />
  <h1>Feed</h1>
  {#if entries?.length}
    <ol>
      {#each entries as { person, run, timezone } (`${person?.id ?? 'me'} ${run.id}`)}
        <li>
          {#if person}<a class="who" href="/friends/{person.id}" onclick={follow}><Avatar {person} /><b>{person.name}</b></a>
          {:else}<a class="who" href="/profile" onclick={follow}><Avatar {user} /><b>{tr('Du', 'You')}</b></a>{/if}
          <RunItem {run} {timezone} {source} {load} owner={person ?? undefined} href={person ? `/friends/${person.id}/runs/${run.id}` : `/runs/${run.id}`} />
        </li>
      {/each}
    </ol>
    {#if entries.some((e) => e.run.name.includes(' in '))}
      <p class="soft">{tr('Ortsnamen: ©', 'Place names: ©')} <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">{tr('OpenStreetMap-Mitwirkende', 'OpenStreetMap contributors')}</a></p>
    {/if}
  {:else if entries}
    <p class="panel">{tr('Hier erscheinen deine Läufe und die deiner Freunde, sobald es welche gibt.', 'Your runs and those of your friends appear here as soon as there are any.')}</p>
  {:else if !error}<p class="soft">{tr('Läufe werden geladen …', 'Loading runs …')}</p>{/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if next !== null}<button class="more" onclick={more} disabled={busy}>{tr('Ältere Läufe', 'Older runs')}</button>{/if}
</main>

<style>
  ol { display: grid; gap: 16px; margin: 0; padding: 0; list-style: none; }
  li { overflow: hidden; border-radius: 20px; background: var(--panel); }
  .who { display: flex; align-items: center; gap: 12px; padding: 14px 20px 0; color: inherit; text-decoration: none; overflow-wrap: anywhere; }
  .who:hover b { text-decoration: underline; }
  .more { justify-self: center; }
</style>
