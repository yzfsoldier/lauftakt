<script lang="ts">
  import { tr } from './lang'
  import { untrack } from 'svelte'
  import { api, message } from './api'
  import { shrink } from './picture'
  import type { Load } from './session'

  let { id, photos: first, load, token }: { id: string; photos: string[]; load: Load; /** Geteilter Lauf, nur zum Ansehen. */ token?: string } = $props()
  let photos = $state.raw(untrack(() => first))
  let input = $state<HTMLInputElement>()
  let viewer = $state<HTMLDialogElement>()
  let shown = $state(0)
  let progress = $state('')
  let error = $state('')
  let asking = $state(false)
  const address = (photo: string) => `/api/${token ? `shared/${encodeURIComponent(token)}` : `runs/${id}`}/photos/${photo}`
  const label = (i: number) => tr(`Bild ${i + 1} von ${photos.length}`, `Picture ${i + 1} of ${photos.length}`)

  async function add() {
    const files = [...(input?.files ?? [])]
    error = ''
    for (const [i, file] of files.entries()) {
      progress = files.length > 1 ? tr(`Bild ${i + 1} von ${files.length} wird hochgeladen …`, `Uploading picture ${i + 1} of ${files.length} …`) : tr('Bild wird hochgeladen …', 'Uploading picture …')
      let failed = ''
      try {
        const image = await shrink(file)
        await load(async () => void (photos = await api<string[]>('POST', `/runs/${id}/photos`, image)), (text) => (failed = text))
      } catch (e) {
        failed = message(e)
      }
      // Die übrigen trotzdem versuchen und sagen, welches fehlt.
      if (failed) error += `${error ? ' ' : ''}${file.name}: ${failed}`
    }
    progress = ''
    if (input) input.value = ''
  }

  function open(i: number) {
    shown = i
    asking = false
    viewer?.showModal()
  }

  function turn(by: number) {
    shown = (shown + by + photos.length) % photos.length
    asking = false
  }

  function key(event: KeyboardEvent) {
    if (event.key === 'ArrowLeft') turn(-1)
    else if (event.key === 'ArrowRight') turn(1)
  }

  async function remove() {
    error = ''
    await load(async () => {
      photos = await api<string[]>('DELETE', `/runs/${id}/photos/${photos[shown]}`)
      shown = Math.min(shown, photos.length - 1)
    }, (text) => (error = text))
    asking = false
    if (!photos.length || error) viewer?.close()
  }
</script>

<section class="panel">
  <h2>{tr('Bilder', 'Pictures')}</h2>
  {#if photos.length}
    <div class="grid">
      {#each photos as photo, i (photo)}
        <button class="thumb" onclick={() => open(i)}><img src={address(photo)} alt={label(i)} loading="lazy" /></button>
      {/each}
    </div>
  {:else}
    <p class="soft">{tr('Etwa Urkunde, Siegerfoto oder was es unterwegs zu sehen gab. Teilst du den Lauf, sind sie dort auch zu sehen.', 'Such as a certificate, a winner’s photo or what you saw along the way. If you share the run, they can be seen there too.')}</p>
  {/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if progress}<p class="soft" role="status">{progress}</p>{/if}
  {#if !token}
  <input bind:this={input} type="file" accept="image/*" multiple hidden onchange={add} />
  <button class="add" onclick={() => input?.click()} disabled={!!progress}>{tr('Bilder hinzufügen', 'Add pictures')}</button>
  {/if}
</section>

<dialog bind:this={viewer} onkeydown={key} aria-label={tr('Bild ansehen', 'View picture')}>
  {#if photos[shown]}
    <img src={address(photos[shown])} alt={label(shown)} />
    <div class="bar">
      {#if asking}
        <span>{tr('Dieses Bild überall löschen?', 'Delete this picture everywhere?')}</span>
        <button class="main" onclick={remove}>{tr('Löschen', 'Delete')}</button>
        <button onclick={() => (asking = false)}>{tr('Abbrechen', 'Cancel')}</button>
      {:else}
        {#if photos.length > 1}
          <button onclick={() => turn(-1)} aria-label={tr('Vorheriges Bild', 'Previous picture')}>←</button>
          <span>{shown + 1} / {photos.length}</span>
          <button onclick={() => turn(1)} aria-label={tr('Nächstes Bild', 'Next picture')}>→</button>
        {/if}
        {#if !token}<button onclick={() => (asking = true)}>{tr('Löschen', 'Delete')}</button>{/if}
        <button onclick={() => viewer?.close()}>{tr('Schließen', 'Close')}</button>
      {/if}
    </div>
  {/if}
</dialog>

<style>
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(96px, 1fr)); gap: 8px; }
  .thumb { min-height: 0; padding: 0; border-radius: 12px; overflow: hidden; aspect-ratio: 1; }
  .thumb img { display: block; width: 100%; height: 100%; object-fit: cover; }
  .add { justify-self: start; }
  dialog { width: 100vw; height: 100dvh; max-width: none; max-height: none; margin: 0; padding: 0; border: 0; background: #111; color: #fff; }
  dialog[open] { display: grid; grid-template-rows: minmax(0, 1fr) auto; }
  dialog > img { width: 100%; height: 100%; object-fit: contain; }
  .bar { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 8px; padding: 12px; }
</style>
