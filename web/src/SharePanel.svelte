<script lang="ts">
  import { tr } from './lang'
  import { onMount } from 'svelte'
  import { api, type ShareLink } from './api'
  import { dateTime } from './format'
  import type { Load } from './session'

  let { id, timezone, located, load }: { id: string; timezone: string; /** Der Lauf hat eine Strecke. */ located: boolean; load: Load } = $props()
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
      return await api<ShareLink>('GET', `/runs/${id}/share`)
    })

  async function copy() {
    if (!link?.url) return
    try {
      await navigator.clipboard.writeText(link.url)
      copied = true
    } catch {
      error = tr('Kopieren geht hier nicht. Bitte den Link markieren.', 'Copying does not work here. Please select the link.')
    }
  }
</script>

<section class="panel">
  <h2>{tr('Lauf teilen', 'Share run')}</h2>
  <p class="soft">
    {tr(`${link?.url ? 'Jeder mit diesem Link sieht den Lauf, auch ohne Konto.' : 'Erstellt einen Link, mit dem jeder diesen Lauf ohne Konto ansehen kann.'} Auch deine Bilder zum Lauf sind dort zu sehen. Bewertung, Notizen und KI-Bericht sind nicht dabei.`, `${link?.url ? 'Anyone with this link can see the run, even without an account.' : 'Creates a link that lets anyone view this run without an account.'} Your pictures of the run can be seen there too. Rating, notes and AI report are not included.`)}
    {#if link}{link.until ? tr(`Der Link gilt bis ${dateTime(link.until, timezone)}.`, `The link works until ${dateTime(link.until, timezone)}.`) : tr(`Der Link gilt ${link.hours} Stunden.`, `The link works for ${link.hours} hours.`)}{/if}
  </p>
  {#if located}
    <label class="check">
      <input type="checkbox" bind:checked={hideEnds} onchange={() => link?.url && share()} disabled={busy || !link} />
      <span>{tr('Start und Ziel auf der Karte verbergen', 'Hide start and finish on the map')} <small>{tr('Strecke im Umkreis von 200 m, etwa um dein Zuhause', 'Route within 200 m, for example around your home')}</small></span>
    </label>
  {/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  {#if link?.url}
    <p class="link">{link.url}</p>
    <div>
      <button class="main" onclick={copy}>{copied ? tr('Kopiert', 'Copied') : tr('Link kopieren', 'Copy link')}</button>
      <a class="button" href={link.url} target="_blank" rel="noopener">{tr('Ansehen', 'View')}</a>
      <button onclick={end} disabled={busy}>{tr('Nicht mehr teilen', 'Stop sharing')}</button>
    </div>
  {:else}
    <div><button onclick={share} disabled={busy || !link}>{tr('Link erstellen', 'Create link')}</button></div>
  {/if}
</section>

<style>
  div { display: flex; flex-wrap: wrap; gap: 8px; }
  .link { padding: 12px 14px; border-radius: 12px; background: var(--field); overflow-wrap: anywhere; user-select: all; }
  .check { display: flex; gap: 12px; align-items: start; }
  .check input { flex: none; width: 22px; min-height: 22px; margin: 0; accent-color: var(--accent); }
  .check small { display: block; }
</style>
