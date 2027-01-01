<script lang="ts">
  import { tr } from './lang'
  import { api, type Shoe } from './api'
  import { km } from './format'
  import type { Load } from './session'

  let { load }: { load: Load } = $props()
  let shoes = $state.raw<Shoe[]>()
  /** Kennung des Schuhs im Formular, leer für einen neuen. */
  let editing = $state<string | null>(null)
  let removing = $state(false)
  let model = $state('')
  let size = $state('')
  let start = $state('')
  let active = $state(false)
  let busy = $state(false)
  let error = $state('')

  const refresh = async () => {
    shoes = await api<Shoe[]>('GET', '/shoes')
  }
  async function run(action: () => Promise<unknown>) {
    busy = true
    error = ''
    await load(async () => {
      await action()
      await refresh()
      editing = null
    }, (text) => (error = text))
    busy = false
  }

  function open(shoe?: Shoe) {
    editing = shoe?.id ?? ''
    model = shoe?.model ?? ''
    size = shoe?.size ?? ''
    start = shoe?.startM ? km(shoe.startM) : ''
    active = shoe ? shoe.active : !shoes?.some((s) => s.active)
    removing = false
    error = ''
  }

  function save(event: SubmitEvent) {
    event.preventDefault()
    // Wie Shoe.parseKm in der App.
    const match = /^(\d{1,5})(?:[.,](\d{1,2}))?$/.exec(start.trim() || '0')
    if (!match) {
      error = tr('Bitte gib die Kilometer als Zahl ein, etwa 412,5.', 'Please enter the kilometres as a number, for example 412.5.')
      return
    }
    const startM = Number(match[1]) * 1000 + Number((match[2] ?? '').padEnd(2, '0')) * 10
    run(() => api('POST', '/shoes', { id: editing || null, model, size, startM, active }))
  }

  const activate = (shoe: Shoe) => run(() => api('POST', '/shoes', { id: shoe.id, model: shoe.model, size: shoe.size, startM: shoe.startM, active: true }))

  // svelte-ignore state_referenced_locally
  load(refresh, (text) => (error = text))
</script>

<section class="panel">
  <h2>{tr('Schuhe', 'Shoes')}</h2>
  <p class="soft">{tr('Neue Läufe zählen automatisch für den aktiven Schuh. Bei jedem Lauf kannst du auch einen anderen wählen.', 'New runs count automatically for the active pair. You can also choose a different pair for each run.')}</p>
  {#if shoes?.length}
    <ul>
      {#each shoes as shoe (shoe.id)}
        <li>
          <div>
            <p class="name">{shoe.model}{#if shoe.active}<span class="badge">{tr('Aktiv', 'Active')}</span>{/if}</p>
            <p class="soft">{tr(`${shoe.size ? `Größe ${shoe.size} · ` : ''}${km(shoe.distanceM)} km · ${shoe.runs === 1 ? '1 Lauf' : `${shoe.runs} Läufe`}`, `${shoe.size ? `Size ${shoe.size} · ` : ''}${km(shoe.distanceM)} km · ${shoe.runs === 1 ? '1 run' : `${shoe.runs} runs`}`)}</p>
          </div>
          <div class="actions">
            {#if !shoe.active}<button onclick={() => activate(shoe)} disabled={busy} aria-label={tr(`${shoe.model} aktiv setzen`, `Set ${shoe.model} active`)}>{tr('Aktiv setzen', 'Set active')}</button>{/if}
            <button onclick={() => open(shoe)} disabled={busy} aria-label={tr(`${shoe.model} bearbeiten`, `Edit ${shoe.model}`)}>{tr('Bearbeiten', 'Edit')}</button>
          </div>
        </li>
      {/each}
    </ul>
  {/if}
  {#if editing !== null}
    <form onsubmit={save}>
      <h3>{editing ? tr('Schuh bearbeiten', 'Edit shoes') : tr('Neuer Schuh', 'New shoes')}</h3>
      <label>{tr('Modell', 'Model')} <input bind:value={model} maxlength="60" required /></label>
      <label>{tr('Größe', 'Size')} <input bind:value={size} maxlength="12" /></label>
      <label>
        {tr('Schon gelaufene Kilometer', 'Kilometres already run')} <input bind:value={start} inputmode="decimal" placeholder="0" maxlength="8" />
        <small>{tr('Was du mit dem Schuh gelaufen bist, bevor Lauftakt mitgezählt hat.', 'What you ran in these shoes before Lauftakt started counting.')}</small>
      </label>
      <label class="check"><input type="checkbox" bind:checked={active} /> <span>{tr('Aktiv', 'Active')} <small>{tr('Gilt für Läufe ab jetzt.', 'Applies to runs from now on.')}</small></span></label>
      {#if error}<p class="error" role="alert">{error}</p>{/if}
      {#if removing}
        <p>{tr('Schuh löschen? Die Läufe bleiben, sind aber keinem Schuh mehr zugeordnet.', 'Delete these shoes? The runs stay, but no longer belong to any shoes.')}</p>
        <div class="actions">
          <button type="button" class="main" onclick={() => run(() => api('DELETE', `/shoes/${editing}`))} disabled={busy}>{tr('Endgültig löschen', 'Delete permanently')}</button>
          <button type="button" onclick={() => (removing = false)} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
        </div>
      {:else}
        <div class="actions">
          <button class="main" disabled={busy}>{tr('Speichern', 'Save')}</button>
          <button type="button" onclick={() => (editing = null)} disabled={busy}>{tr('Abbrechen', 'Cancel')}</button>
          {#if editing}<button type="button" onclick={() => (removing = true)} disabled={busy}>{tr('Löschen', 'Delete')}</button>{/if}
        </div>
      {/if}
    </form>
  {:else}
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <button class="add" onclick={() => open()} disabled={busy || !shoes}>{tr('Schuh hinzufügen', 'Add shoes')}</button>
  {/if}
</section>

<style>
  form { max-width: 400px; }
  h3 { margin: 0; font-size: 16px; }
  li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px 16px; }
  li + li { margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--line); }
  .name { overflow-wrap: anywhere; }
  .badge { margin-left: 8px; padding: 2px 10px; border-radius: 12px; background: var(--field); color: var(--good); font-size: 14px; font-weight: 600; }
  .actions { display: flex; flex-wrap: wrap; gap: 8px; }
  .add { justify-self: start; }
  .check { display: flex; gap: 12px; align-items: start; }
  .check input { flex: none; width: 22px; min-height: 22px; margin: 0; accent-color: var(--accent); }
  .check small { display: block; }
</style>
