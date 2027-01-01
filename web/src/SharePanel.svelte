<script lang="ts">
  import { onMount } from 'svelte'
  import { api, type ShareLink } from './api'
  import type { Load } from './session'

  let { id, located, load }: { id: string; /** Der Lauf hat eine Strecke. */ located: boolean; load: Load } = $props()
  let link = $state.raw<ShareLink>()
  let hideEnds = $state(true)
  let busy = $state(false)
  let copied = $state(false)
  let error = $state('')

  async function run(action: () => Promise<ShareLink>) {
    busy = true
    error = ''
    copied = false
    await load(async () => {
      link = await action()
      hideEnds = link.hideEnds
    }, (text) => (error = text))
    busy = false
  }
  onMount(() => void run(() => api('GET', `/runs/${id}/share`)))

  const share = () => run(() => api('POST', `/runs/${id}/share`, { hideEnds }))
  const end = () =>
    run(async () => {
      await api('DELETE', `/runs/${id}/share`)
      return { url: null, hideEnds: true }
    })

  async function copy() {
    if (!link?.url) return
    try {
      await navigator.clipboard.writeText(link.url)
      copied = true
    } catch {
      error = 'Kopieren geht hier nicht. Bitte den Link markieren.'
    }
  }
</script>

<section class="panel">
  <h2>Lauf teilen</h2>
  <p class="soft">
    {link?.url ? 'Jeder mit diesem Link sieht den Lauf, auch ohne Konto.' : 'Erstellt einen Link, mit dem jeder diesen Lauf ohne Konto ansehen kann.'}
    Bewertung, Notizen und KI-Bericht sind nicht dabei.
  </p>
  {#if located}
    <label class="check">
      <input type="checkbox" bind:checked={hideEnds} onchange={() => link?.url && share()} disabled={busy || !link} />
      <span>Start und Ziel auf der Karte verbergen <small>Strecke im Umkreis von 200 m, etwa um dein Zuhause</small></span>
    </label>
  {/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if link?.url}
    <p class="link">{link.url}</p>
    <div>
      <button class="main" onclick={copy}>{copied ? 'Kopiert' : 'Link kopieren'}</button>
      <a class="button" href={link.url} target="_blank" rel="noopener">Ansehen</a>
      <button onclick={end} disabled={busy}>Nicht mehr teilen</button>
    </div>
  {:else}
    <div><button onclick={share} disabled={busy || !link}>Link erstellen</button></div>
  {/if}
</section>

<style>
  div { display: flex; flex-wrap: wrap; gap: 8px; }
  .link { padding: 12px 14px; border-radius: 12px; background: var(--field); overflow-wrap: anywhere; user-select: all; }
  .check { display: flex; gap: 12px; align-items: start; }
  .check input { flex: none; width: 22px; min-height: 22px; margin: 0; accent-color: var(--accent); }
  .check small { display: block; }
</style>
