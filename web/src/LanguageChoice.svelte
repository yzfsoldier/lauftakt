<script lang="ts">
  import { choose, chosen, language, LANGUAGES, tr, type Language } from './lang'

  /** Klein unter der Anmeldung und auf geteilten Läufen, sonst als eigener Abschnitt. */
  let { small = false }: { small?: boolean } = $props()
  const change = (event: Event & { currentTarget: HTMLSelectElement }) => choose((event.currentTarget.value || null) as Language | null)
</script>

{#snippet select()}
  <select value={small ? language : (chosen ?? '')} onchange={change} aria-label="Sprache / Language">
    {#if !small}<option value="">{tr('Wie im Browser', 'Same as the browser')}</option>{/if}
    {#each LANGUAGES as [code, name] (code)}<option value={code}>{name}</option>{/each}
  </select>
{/snippet}

{#if small}
  <div class="small">{@render select()}</div>
{:else}
  <section class="panel">
    <h2>{tr('Sprache', 'Language')}</h2>
    <p class="soft">{tr('Gilt in diesem Browser, auch für Mails und neue KI-Berichte. Die App hat eine eigene Einstellung.', 'Applies in this browser, and to emails and new AI reports. The app has its own setting.')}</p>
    <div class="wide">{@render select()}</div>
  </section>
{/if}

<style>
  .wide { max-width: 400px; }
  .small { justify-self: center; }
  .small select { min-height: 44px; background: none; color: var(--soft); font-size: 15px; }
</style>
