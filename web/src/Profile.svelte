<script lang="ts">
  import { tr } from './lang'
  import { api, type User } from './api'
  import Avatar from './Avatar.svelte'
  import Bio from './Bio.svelte'
  import MapStyle from './MapStyle.svelte'
  import Notices from './Notices.svelte'
  import { prepare } from './picture'
  import Privacy from './Privacy.svelte'
  import RealName from './RealName.svelte'
  import { follow } from './router.svelte'
  import ShoeList from './ShoeList.svelte'
  import type { Load } from './session'
  import Timezone from './Timezone.svelte'
  import Training from './Training.svelte'

  let { user, load, onchange }: { user: User; load: Load; onchange: (user: User) => void } = $props()
  let input = $state<HTMLInputElement>()
  let busy = $state(false)
  let error = $state('')

  async function change(action: () => Promise<User>) {
    busy = true
    error = ''
    await load(async () => onchange(await action()), (text) => (error = text))
    busy = false
  }
  async function choose() {
    const file = input?.files?.[0]
    if (file) await change(async () => api<User>('POST', '/me/picture', await prepare(file)))
    // Sonst ließe sich dasselbe Bild nicht noch einmal wählen.
    if (input) input.value = ''
  }
</script>

<main>
  <a class="back" href="/account" onclick={follow}>{tr('← Konto', '← Account')}</a>
  <h1>{tr('Profil', 'Profile')}</h1>
  <section class="panel">
    <h2>{tr('Profilbild', 'Profile picture')}</h2>
    <Avatar {user} large />
    <p class="soft">{tr('Wird quadratisch aus der Mitte zugeschnitten. Wer es sehen kann, stellst du unter „Privatsphäre“ ein.', 'Is cropped to a square from the centre. You choose who can see it under “Privacy”.')}</p>
    {#if error}<p class="error" role="alert">{error}</p>{/if}
    <div>
      <input bind:this={input} type="file" accept="image/*" onchange={choose} aria-label={tr('Profilbild auswählen', 'Choose profile picture')} hidden />
      <button onclick={() => input?.click()} disabled={busy}>{user.picture ? tr('Bild ändern', 'Change picture') : tr('Bild auswählen', 'Choose picture')}</button>
      {#if user.picture}<button onclick={() => change(() => api<User>('DELETE', '/me/picture'))} disabled={busy}>{tr('Entfernen', 'Remove')}</button>{/if}
    </div>
  </section>
  <RealName {user} {load} {onchange} />
  <Bio {user} {load} {onchange} />
  <Privacy {user} {load} {onchange} />
  <Notices {load} />
  <Training {load} />
  <ShoeList {load} />
  <MapStyle {load} />
  <Timezone {user} {load} {onchange} />
</main>

<style>
  .back { justify-self: start; }
  div { display: flex; flex-wrap: wrap; gap: 8px; }
</style>
