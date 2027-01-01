<script lang="ts">
  import { tr } from './lang'
  import { api, type ShareRow } from './api'
  import { dateTime, km } from './format'
  import { follow } from './router.svelte'
  import type { Load } from './session'

  let { timezone, load }: { timezone: string; load: Load } = $props()
  let rows = $state.raw<ShareRow[]>([])
  let busy = $state(false)
  let error = $state('')

  const refresh = async () => {
    rows = await api<ShareRow[]>('GET', '/shares')
  }
  async function end(row: ShareRow) {
    busy = true
    error = ''
    await load(async () => {
      await api('DELETE', `/runs/${row.run.id}/share`)
      await refresh()
    }, (text) => (error = text))
    busy = false
  }
  // svelte-ignore state_referenced_locally
  load(refresh, (text) => (error = text))
</script>

{#if rows.length || error}
  <section class="panel">
    <h2>{tr('Geteilte Läufe', 'Shared runs')}</h2>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <ul>
      {#each rows as row (row.run.id)}
        <li>
          <div>
            <a href="/laeufe/{row.run.id}" onclick={follow}>{row.run.name}</a>
            <p class="soft">{dateTime(row.run.id, timezone)} · {km(row.run.distanceM)} km</p>
            <p class="soft">{tr(`Link gilt bis ${dateTime(row.until, timezone)}`, `Link works until ${dateTime(row.until, timezone)}`)}</p>
          </div>
          <button onclick={() => end(row)} disabled={busy} aria-label={tr(`${row.run.name} vom ${dateTime(row.run.id, timezone)} nicht mehr teilen`, `Stop sharing ${row.run.name} from ${dateTime(row.run.id, timezone)}`)}>{tr('Nicht mehr teilen', 'Stop sharing')}</button>
        </li>
      {/each}
    </ul>
  </section>
{/if}

<style>
  li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px 16px; }
  li + li { margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--line); }
</style>
