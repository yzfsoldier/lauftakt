<script lang="ts">
  import { tr } from './lang'
  import { shown, type User } from './api'

  let { user, large = false }: { user: User; large?: boolean } = $props()
</script>

<!-- Rundes Profilbild, ohne Bild der Anfangsbuchstabe. -->
{#if user.picture}
  <img class={{ large }} src="/api/me/picture?v={user.picture}" alt={tr('Dein Profilbild', 'Your profile picture')} />
{:else}
  <span class={{ large }} aria-hidden="true">{[...shown(user)][0]?.toUpperCase()}</span>
{/if}

<style>
  img, span { flex: none; width: 56px; height: 56px; border-radius: 50%; object-fit: cover; }
  span { display: grid; place-items: center; background: var(--accent); color: var(--on-accent); font-size: 24px; font-weight: 600; }
  .large { width: 120px; height: 120px; }
  span.large { font-size: 48px; }
</style>
