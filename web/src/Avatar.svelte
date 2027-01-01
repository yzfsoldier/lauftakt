<script lang="ts">
  import { tr } from './lang'
  import { shown, type Person, type User } from './api'

  // Das eigene Bild oder das eines anderen Kontos.
  let { user, person, large = false }: { user?: User; person?: Person; large?: boolean } = $props()
  const picture = $derived(person?.picture ?? user?.picture)
  const name = $derived(person ? person.name : user ? shown(user) : '')
</script>

<!-- Rundes Profilbild, ohne Bild der Anfangsbuchstabe. -->
{#if picture}
  <img class={{ large }} src="/api/{person ? `people/${person.id}` : 'me'}/picture?v={picture}" alt={person ? tr(`Profilbild von ${name}`, `Profile picture of ${name}`) : tr('Dein Profilbild', 'Your profile picture')} />
{:else}
  <span class={{ large }} aria-hidden="true">{[...name][0]?.toUpperCase()}</span>
{/if}

<style>
  img, span { flex: none; width: 56px; height: 56px; border-radius: 50%; object-fit: cover; }
  span { display: grid; place-items: center; background: var(--accent); color: var(--on-accent); font-size: 24px; font-weight: 600; }
  .large { width: 120px; height: 120px; }
  span.large { font-size: 48px; }
</style>
