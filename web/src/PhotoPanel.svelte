<script lang="ts">
  import { tr } from './lang'
  import { untrack } from 'svelte'
  import { api, message, type Photo } from './api'
  import { shrink } from './picture'
  import type { Load } from './session'

  let { id, photos: first, load, token }: { id: string; photos: Photo[]; load: Load; /** Geteilter Lauf, nur zum Ansehen. */ token?: string } = $props()
  let photos = $state.raw(untrack(() => first))
  let input = $state<HTMLInputElement>()
  let viewer = $state<HTMLDialogElement>()
  let shown = $state(0)
  let progress = $state('')
  let error = $state('')
  let asking = $state(false)
  let editing = $state(false)
  let caption = $state('')
  let busy = $state(false)
  let viewError = $state('')
  const address = ({ id: photo }: Photo) => `/api/${token ? `shared/${encodeURIComponent(token)}` : `runs/${id}`}/photos/${photo}`
  const label = (i: number) => tr(`Bild ${i + 1} von ${photos.length}`, `Picture ${i + 1} of ${photos.length}`)

  async function add() {
    const files = [...(input?.files ?? [])]
    error = ''
    for (const [i, file] of files.entries()) {
      progress = files.length > 1 ? tr(`Bild ${i + 1} von ${files.length} wird hochgeladen …`, `Uploading picture ${i + 1} of ${files.length} …`) : tr('Bild wird hochgeladen …', 'Uploading picture …')
      let failed = ''
      try {
        const image = await shrink(file)
        await load(async () => void (photos = await api<Photo[]>('POST', `/runs/${id}/photos`, image)), (text) => (failed = text))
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
    asking = editing = false
    viewError = ''
    viewer?.showModal()
  }

  function turn(by: number) {
    shown = (shown + by + photos.length) % photos.length
    asking = false
    viewError = ''
  }

  function key(event: KeyboardEvent) {
    // Beim Schreiben bewegen die Pfeile den Cursor.
    if (editing) return
    if (event.key === 'ArrowLeft') turn(-1)
    else if (event.key === 'ArrowRight') turn(1)
  }

  function describe() {
    caption = photos[shown].caption
    viewError = ''
    editing = true
  }

  async function save(event: SubmitEvent) {
    event.preventDefault()
    busy = true
    viewError = ''
    await load(async () => {
      photos = await api<Photo[]>('POST', `/runs/${id}/photos/${photos[shown].id}/caption`, { caption })
      editing = false
    }, (text) => (viewError = text))
    busy = false
  }

  async function remove() {
    error = ''
    await load(async () => {
      photos = await api<Photo[]>('DELETE', `/runs/${id}/photos/${photos[shown].id}`)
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
      {#each photos as photo, i (photo.id)}
        <div>
          <button class="thumb" onclick={() => open(i)}><img src={address(photo)} alt={photo.caption ? `${label(i)}: ${photo.caption}` : label(i)} loading="lazy" /></button>
          {#if photo.caption}<p class="soft caption">{photo.caption}</p>{/if}
        </div>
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
      {#if photos[shown].caption && !editing}<p>{photos[shown].caption}</p>{/if}
      {#if viewError}<p role="alert">{viewError}</p>{/if}
      {#if editing}
        <form onsubmit={save}>
          <!-- svelte-ignore a11y_autofocus -->
          <input bind:value={caption} maxlength="200" aria-label={tr('Beschreibung', 'Description')} placeholder={tr('Was ist zu sehen?', 'What does it show?')} autocomplete="off" autofocus />
          <button class="main" disabled={busy}>{tr('Speichern', 'Save')}</button>
          <button type="button" onclick={() => (editing = false)} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
        </form>
      {:else if asking}
        <span>{tr('Dieses Bild überall löschen?', 'Delete this picture everywhere?')}</span>
        <button class="main" onclick={remove}>{tr('Löschen', 'Delete')}</button>
        <button onclick={() => (asking = false)}>{tr('Abbrechen', 'Cancel')}</button>
      {:else}
        {#if photos.length > 1}
          <button onclick={() => turn(-1)} aria-label={tr('Vorheriges Bild', 'Previous picture')}>←</button>
          <span>{shown + 1} / {photos.length}</span>
          <button onclick={() => turn(1)} aria-label={tr('Nächstes Bild', 'Next picture')}>→</button>
        {/if}
        {#if !token}
          <button onclick={describe}>{tr('Beschreiben', 'Describe')}</button>
          <button onclick={() => (asking = true)}>{tr('Löschen', 'Delete')}</button>
        {/if}
        <button onclick={() => viewer?.close()}>{tr('Schließen', 'Close')}</button>
      {/if}
    </div>
  {/if}
</dialog>

<style>
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(96px, 1fr)); gap: 8px; }
  .caption { margin-top: 4px; font-size: 13px; line-height: 1.3; overflow-wrap: anywhere; }
  .thumb { display: block; width: 100%; min-height: 0; padding: 0; border-radius: 12px; overflow: hidden; aspect-ratio: 1; }
  .thumb img { display: block; width: 100%; height: 100%; object-fit: cover; }
  .add { justify-self: start; }
  dialog { width: 100vw; height: 100dvh; max-width: none; max-height: none; margin: 0; padding: 0; border: 0; background: #111; color: #fff; }
  dialog[open] { display: grid; grid-template-rows: minmax(0, 1fr) auto; }
  dialog > img { width: 100%; height: 100%; object-fit: contain; }
  .bar p { width: 100%; text-align: center; overflow-wrap: anywhere; }
  .bar form { display: flex; flex-wrap: wrap; justify-content: center; gap: 8px; width: 100%; max-width: 720px; }
  .bar input { flex: 1 1 260px; width: auto; color: var(--ink); }
  .bar { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 8px; padding: 12px; }
</style>
