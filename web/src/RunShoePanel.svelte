<script lang="ts">
  import { tr } from './lang'
  import { api, type RunShoe, type Shoe } from './api'
  import type { Load } from './session'

  let { id, shoe, load, onsaved }: { id: string; shoe: RunShoe | null; load: Load; onsaved: () => Promise<void> } = $props()
  let shoes = $state.raw<Shoe[]>([])
  let busy = $state(false)
  let error = $state('')

  async function choose(event: Event & { currentTarget: HTMLSelectElement }) {
    const select = event.currentTarget
    busy = true
    error = ''
    await load(async () => {
      await api('POST', `/runs/${id}/shoe`, { shoe: select.value || null })
      await onsaved()
    }, (text) => {
      error = text
      select.value = shoe?.id ?? ''
    })
    busy = false
  }
  // svelte-ignore state_referenced_locally
  load(async () => {
    shoes = await api<Shoe[]>('GET', '/shoes')
  }, (text) => (error = text))
</script>

{#if shoes.length || error}
  <section class="panel">
    <h2>{tr('Schuh', 'Shoes')}</h2>
    {#if shoes.length}
      <select aria-label={tr('Schuh', 'Shoes')} value={shoe?.id ?? ''} onchange={choose} disabled={busy}>
        <option value="">{tr('Kein Schuh', 'No shoes')}</option>
        {#each shoes as option (option.id)}
          <option value={option.id}>{option.size ? tr(`${option.model}, Größe ${option.size}`, `${option.model}, size ${option.size}`) : option.model}</option>
        {/each}
      </select>
    {/if}
    {#if error}<p class="error" role="alert">{error}</p>{/if}
  </section>
{/if}
