<script lang="ts">
  import type { NewRecord } from './api'
  import { tr } from './lang'
  import { recordName, recordValue } from './records'

  let { records }: { records: NewRecord[] } = $props()
</script>

<section class="panel">
  <h2>
    <!-- Derselbe Pokal wie ic_trophy.xml in der App. -->
    <svg viewBox="0 0 24 24" width="28" height="28" aria-hidden="true"><path d="M19 5h-2V3H7v2H5C3.9 5 3 5.9 3 7v1c0 2.55 1.92 4.63 4.39 4.94.63 1.5 1.98 2.63 3.61 2.96V19H7v2h10v-2h-4v-3.1c1.63-.33 2.98-1.46 3.61-2.96C19.08 12.63 21 10.55 21 8V7c0-1.1-.9-2-2-2zM5 8V7h2v3.82C5.84 10.4 5 9.3 5 8zm14 0c0 1.3-.84 2.4-2 2.82V7h2v1z" /></svg>
    {records.length === 1 ? tr('Neuer Rekord', 'New record') : tr(`${records.length} neue Rekorde`, `${records.length} new records`)}
  </h2>
  <ul>
    {#each records as record (record.kind + record.meters)}
      <li>
        <span><span>{recordName(record)}</span> <span class="soft">{tr('Vorher ', 'Before: ')}{recordValue(record.kind, record.previous)}{record.beaten ? tr(', inzwischen überboten', ', beaten since') : ''}</span></span>
        <b>{recordValue(record.kind, record.value)}</b>
      </li>
    {/each}
  </ul>
</section>

<style>
  h2 { display: flex; align-items: center; gap: 12px; }
  svg { flex: none; fill: var(--accent); }
  ul { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 12px 32px; }
  li { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
  li > span { display: grid; }
  b { flex: none; font-size: 20px; font-weight: 600; font-variant-numeric: tabular-nums; }
</style>
