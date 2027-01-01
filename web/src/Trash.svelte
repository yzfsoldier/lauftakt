<script lang="ts">
  import { locale, tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type TrashRow } from './api'
  import { dateTime, km } from './format'
  import { follow } from './router.svelte'
  import type { Load } from './session'

  let { timezone, load }: { timezone: string; load: Load } = $props()
  let rows = $state.raw<TrashRow[]>()
  let error = $state('')
  let busy = $state(false)
  /** Lauf, dessen endgültiges Löschen noch zu bestätigen ist. */
  let asked = $state<number | null>(null)

  const day = $derived(new Intl.DateTimeFormat(locale, { dateStyle: 'long', timeZone: timezone }))
  const fail = (text: string) => (error = text)
  const fetchRows = async () => {
    rows = await api<TrashRow[]>('GET', '/trash')
  }
  onMount(() => void load(fetchRows, fail))

  async function change(action: () => Promise<void>) {
    busy = true
    error = ''
    await load(async () => {
      await action()
      asked = null
      await fetchRows()
    }, fail)
    busy = false
  }
</script>

<main>
  <a class="back" href="/" onclick={follow}>{tr('← Verlauf', '← History')}</a>
  <div>
    <h1>{tr('Papierkorb', 'Trash')}</h1>
    <p class="soft">{tr('Gelöschte Läufe bleiben hier 30 Tage. Stellst du einen wieder her, kommt er auch zurück auf dein Handy.', 'Deleted runs stay here for 30 days. If you restore one, it also comes back to your phone.')}</p>
  </div>
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if rows && !rows.length}<p class="panel">{tr('Der Papierkorb ist leer.', 'The trash is empty.')}</p>{/if}
  {#if rows?.length}
    <ul class="panel">
      {#each rows as { run, until } (run.id)}
        <li>
          <div>
            <p><b>{run.name}</b> · {km(run.distanceM)} km</p>
            <p class="soft">{tr(`${dateTime(run.id, timezone)} Uhr · wird am ${day.format(until)} endgültig gelöscht`, `${dateTime(run.id, timezone)} · will be deleted permanently on ${day.format(until)}`)}</p>
          </div>
          <div class="buttons">
            {#if asked === run.id}
              <button class="main" onclick={() => change(() => api('DELETE', `/trash/${run.id}`))} disabled={busy}>{tr('Ja, endgültig löschen', 'Yes, delete permanently')}</button>
              <button onclick={() => (asked = null)} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
            {:else}
              <button onclick={() => change(() => api('POST', `/trash/${run.id}/restore`))} disabled={busy}>{tr('Wiederherstellen', 'Restore')}</button>
              <button onclick={() => (asked = run.id)} disabled={busy}>{tr('Endgültig löschen', 'Delete permanently')}</button>
            {/if}
          </div>
        </li>
      {/each}
    </ul>
  {/if}
</main>

<style>
  .back { justify-self: start; }
  li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px 16px; }
  li + li { padding-top: 16px; border-top: 1px solid var(--line); }
  .buttons { display: flex; flex-wrap: wrap; gap: 8px; }
</style>
