<script lang="ts">
  import { tr } from './lang'
  import { api, ApiError, message, type SharedRun } from './api'
  import LanguageChoice from './LanguageChoice.svelte'
  import RunPage from './RunPage.svelte'

  let { token }: { token: string } = $props()
  let shared = $state.raw<SharedRun>()
  let error = $state('')

  async function load() {
    error = ''
    try {
      shared = await api<SharedRun>('GET', `/shared/${encodeURIComponent(token)}`)
    } catch (e) {
      error = e instanceof ApiError && e.status === 404 ? tr('Dieser Lauf wird nicht oder nicht mehr geteilt.', 'This run is not shared, or no longer shared.') : message(e)
    }
  }
  load()
</script>

<header><span class="brand"><img src="/icon.svg" alt="" width="32" height="32" /> Lauftakt</span><LanguageChoice small /></header>
{#if shared}
  <RunPage id={String(shared.run.id)} timezone={shared.timezone} {shared} base={`shared/${encodeURIComponent(token)}`} load={(action) => action()} />
{:else}
  <main>
    {#if error}<p class="error" role="alert">{error}</p>{:else}<p class="soft">{tr('Lauf wird geladen …', 'Loading run …')}</p>{/if}
  </main>
{/if}

<style>
  header { display: flex; justify-content: space-between; align-items: center; max-width: 1120px; margin: 0 auto; padding: 12px 16px 0; }
  .brand { display: flex; align-items: center; gap: 12px; font-size: 20px; font-weight: 700; }
</style>
