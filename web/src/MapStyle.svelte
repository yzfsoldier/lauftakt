<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type MapSource } from './api'
  import type { Load } from './session'

  // Dasselbe wie in der App unter „Karte“, gleicht sich mit ihr ab. Gilt sofort.
  let { load }: { load: Load } = $props()
  let source = $state.raw<MapSource | null>(null)
  let busy = $state(false)
  let error = $state('')
  const fail = (text: string) => (error = text)
  const fetchMap = async () => void (source = (await api<{ source: MapSource | null }>('GET', '/map')).source)
  onMount(() => void load(fetchMap, fail))

  async function save(box: HTMLInputElement) {
    busy = true
    error = ''
    await load(async () => {
      await api('POST', '/me/map', { dark: box.checked })
      await fetchMap()
    }, fail)
    // Nach einem Fehler wieder der gespeicherte Stand.
    box.checked = !!source?.dark
    busy = false
  }
</script>

<!-- Hat der Server die Karte ausgeschaltet, gibt es nichts einzustellen. -->
{#if source}
  <section class="panel">
    <h2>{tr('Karte', 'Map')}</h2>
    <label>
      <input type="checkbox" checked={source.dark} disabled={busy} onchange={(e) => save(e.currentTarget)} />
      <span>{tr('Dunkle Karte', 'Dark map')}<small>{tr('Im hellen und im dunklen Design. Gleicht sich mit der App ab.', 'In the light and the dark theme. Syncs with the app.')}</small></span>
    </label>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
  </section>
{:else if error}<p class="error" role="alert">{error}</p>{/if}

<style>
  label { display: flex; align-items: center; gap: 12px; cursor: pointer; }
  input { flex: none; width: 20px; height: 20px; min-height: 0; margin: 0; padding: 0; accent-color: var(--accent); }
  small { display: block; }
</style>
