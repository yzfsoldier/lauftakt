<script lang="ts">
  import { tr } from './lang'
  import { tick } from 'svelte'
  import { api } from './api'
  import type { Load } from './session'

  let { id, name, automatic, load, onsaved }: { id: string; name: string; /** null: nicht änderbar. */ automatic: string | null; load: Load; onsaved: () => Promise<void> } = $props()
  let editing = $state(false)
  let busy = $state(false)
  let error = $state('')
  let text = $state('')
  let field = $state<HTMLInputElement>()

  async function edit() {
    text = name
    error = ''
    editing = true
    await tick()
    field?.select()
  }

  async function save(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    error = ''
    await load(async () => {
      // Der automatische Name soll sich weiter nach Ort und Sprache richten.
      if (text.trim() !== name) await api('POST', `/runs/${id}/name`, { name: text.trim() === automatic ? '' : text })
      await onsaved()
      editing = false
    }, (message) => (error = message))
    busy = false
  }
</script>

{#if editing}
  <form onsubmit={save}>
    <label>{tr('Name des Laufs', 'Name of the run')} <input bind:this={field} bind:value={text} maxlength="80" autocomplete="off" /></label>
    <p class="soft">{tr(`Leer lassen für „${automatic}“`, `Leave empty for “${automatic}”`)}</p>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <div>
      <button class="main" disabled={busy}>{tr('Speichern', 'Save')}</button>
      <button type="button" onclick={() => (editing = false)} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
    </div>
  </form>
{:else}
  <div class="title">
    <h1>{name}</h1>
    {#if automatic !== null}<button onclick={edit}>{tr('Umbenennen', 'Rename')}</button>{/if}
  </div>
{/if}

<style>
  form { display: grid; gap: 8px; max-width: 480px; margin-bottom: 8px; }
  form div { display: flex; flex-wrap: wrap; gap: 8px; }
  .title { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 4px 12px; }
  h1 { min-width: 0; overflow-wrap: anywhere; }
</style>
