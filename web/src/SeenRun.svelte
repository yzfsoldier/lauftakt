<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type MapSource, type SeenRun } from './api'
  import { follow, route } from './router.svelte'
  import RunPage from './RunPage.svelte'
  import type { Load } from './session'

  // Lauf eines anderen Kontos, das ihn freigegeben hat.
  let { person, id, load }: { person: string; id: string; load: Load } = $props()
  const base = $derived(`people/${person}/runs/${id}`)
  /** Zurück zum Feed, wenn man von dort kam. */
  const fromFeed = route.previous === '/feed'
  let seen = $state.raw<SeenRun>()
  let source = $state.raw<MapSource | null>(null)
  let error = $state('')
  onMount(() => void load(async () => {
    const [found, map] = await Promise.all([api<SeenRun>('GET', `/${base}`), api<{ source: MapSource | null }>('GET', '/map')])
    source = map.source
    seen = found
  }, (text) => (error = text)))
</script>

{#if seen}
  <RunPage {id} timezone={seen.timezone} shared={{ run: seen.run, timezone: seen.timezone, map: source }} {base} likes={seen.likes} back={fromFeed ? { href: '/feed', label: '← Feed' } : { href: `/friends/${person}`, label: `← ${seen.person.name}` }} {load} />
{:else}
  <main>
    <a class="back" href="/friends/{person}" onclick={follow}>{tr('← Zurück', '← Back')}</a>
    {#if error}<p class="error" role="alert">{error}</p>{:else}<p class="soft">{tr('Lauf wird geladen …', 'Loading run …')}</p>{/if}
  </main>
{/if}

<style>
  .back { justify-self: start; }
</style>
