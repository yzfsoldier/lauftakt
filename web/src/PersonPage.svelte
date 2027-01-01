<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type MapSource, type PersonRuns } from './api'
  import Avatar from './Avatar.svelte'
  import FollowButton from './FollowButton.svelte'
  import { follow } from './router.svelte'
  import RunList from './RunList.svelte'
  import type { Load } from './session'

  let { id, load }: { id: string; load: Load } = $props()
  let found = $state.raw<PersonRuns>()
  let source = $state.raw<MapSource | null>()
  let error = $state('')
  let busy = $state(false)
  const fail = (text: string) => (error = text)
  const fetchPerson = async () => void (found = await api<PersonRuns>('GET', `/people/${id}`))
  onMount(() => void load(async () => {
    const map = api<{ source: MapSource | null }>('GET', '/map')
    await Promise.all([fetchPerson(), map.then((m) => (source = m.source))])
  }, fail))

  async function toggle() {
    busy = true
    error = ''
    await load(async () => {
      await api(found!.person.following || found!.person.requested ? 'DELETE' : 'POST', `/people/${id}/follow`)
      // Mit dem Folgen ändert sich auch, was zu sehen ist.
      await fetchPerson()
    }, fail)
    busy = false
  }
</script>

<main>
  <a class="back" href="/friends" onclick={follow}>{tr('← Freunde', '← Friends')}</a>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if found}
    <div class="head">
      <Avatar person={found.person} />
      <div class="name">
        <h1>{found.person.name}</h1>
        <p class="soft">@{found.person.username}{found.person.followsMe ? tr(' · folgt dir', ' · follows you') : ''}</p>
      </div>
      <FollowButton person={found.person} {busy} onclick={toggle} />
    </div>
    {#if found.person.bio}<p class="bio">{found.person.bio}</p>{/if}
    {#if found.runs?.length}
      <RunList runs={found.runs} timezone={found.timezone} {source} href={(run) => `/friends/${id}/runs/${run.id}`} />
      {#if found.runs.some((r) => r.name.includes(' in '))}
        <p class="soft">{tr('Ortsnamen: ©', 'Place names: ©')} <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">{tr('OpenStreetMap-Mitwirkende', 'OpenStreetMap contributors')}</a></p>
      {/if}
    {:else}
      <p class="panel">{found.runs ? tr('Hier gibt es noch keine Läufe.', 'There are no runs here yet.') : found.person.requested ? tr('Deine Anfrage ist noch offen.', 'Your request is still pending.') : found.person.following ? tr('Diese Läufe sind privat.', 'These runs are private.') : tr('Diese Läufe sind für dich nicht freigegeben.', 'These runs are not visible to you.')}</p>
    {/if}
  {:else if !error}<p class="soft">{tr('Wird geladen …', 'Loading …')}</p>{/if}
</main>

<style>
  .back { justify-self: start; }
  .head { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 16px; }
  .name { flex: 1; min-width: 160px; }
  .bio { max-width: 60ch; white-space: pre-line; overflow-wrap: anywhere; }
  h1 { overflow-wrap: anywhere; }
</style>
