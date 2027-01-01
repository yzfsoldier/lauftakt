<script lang="ts">
  import type { MapSource, Person, RunRow } from './api'
  import RunItem from './RunItem.svelte'
  import type { Load } from './session'

  let { runs, timezone, source, owner, load }: { runs: RunRow[]; timezone: string; source: MapSource | null | undefined; /** Bei Läufen eines anderen Kontos. */ owner?: Person; load: Load } = $props()
</script>

<ul>
  {#each runs as run (run.id)}
    <li><RunItem {run} {timezone} {source} {owner} {load} href={owner ? `/friends/${owner.id}/runs/${run.id}` : `/runs/${run.id}`} /></li>
  {/each}
</ul>

<style>
  ul { overflow: hidden; border-radius: 20px; background: var(--panel); }
  li + li { border-top: 1px solid var(--line); }
</style>
