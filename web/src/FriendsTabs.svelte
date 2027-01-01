<script lang="ts">
  import { tr } from './lang'
  import { follow } from './router.svelte'

  let { at, requests }: { at: '/feed' | '/friends'; /** Offene Anfragen. */ requests: number } = $props()
</script>

<nav aria-label={tr('Freunde', 'Friends')}>
  <a href="/feed" onclick={follow} aria-current={at === '/feed' ? 'page' : undefined}>Feed</a>
  <a href="/friends" onclick={follow} aria-current={at === '/friends' ? 'page' : undefined}>{tr('Freunde', 'Friends')}{requests ? ` (${requests})` : ''}</a>
</nav>

<style>
  nav { display: flex; gap: 8px; }
  a { display: inline-flex; align-items: center; min-height: 44px; padding: 0 20px; border-radius: 22px; background: var(--field); color: var(--ink); font-weight: 600; text-decoration: none; }
  a[aria-current] { background: var(--accent); color: var(--on-accent); }
</style>
