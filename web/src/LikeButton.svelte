<script lang="ts">
  import { tr } from './lang'
  import { api, type Likes } from './api'
  import Heart from './Heart.svelte'
  import type { Load } from './session'

  // Nur bei Läufen anderer. [base] ist die Adresse des Laufs.
  let { base, likes, load }: { base: string; likes: Likes; load: Load } = $props()
  // svelte-ignore state_referenced_locally
  let now = $state.raw(likes)
  let busy = $state(false)
  let error = $state('')

  async function toggle() {
    busy = true
    error = ''
    await load(async () => void (now = await api<Likes>(now.mine ? 'DELETE' : 'POST', `/${base}/like`)), (text) => (error = text))
    busy = false
  }
</script>

<div>
  <button aria-pressed={now.mine} onclick={toggle} disabled={busy}><Heart /> {tr('Gefällt mir', 'Like')}</button>
  <span class="soft" role="status">{now.count === 0 ? '' : now.count === 1 ? '1 Like' : `${now.count} Likes`}</span>
</div>
{#if error}<p class="error" role="alert">{error}</p>{/if}

<style>
  div { display: flex; align-items: center; gap: 12px; }
  button { display: inline-flex; align-items: center; gap: 8px; }
</style>
