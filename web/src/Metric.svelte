<script lang="ts">
  let { label, value, unit = '' }: { label: string; value: string | number | null; unit?: string } = $props()
</script>

<div>
  <p class="soft">{label}</p>
  <p><b>{value ?? '–'}</b> <span class="soft">{unit}</span></p>
</div>

<style>
  div { padding: 14px 18px; border-radius: 20px; background: var(--panel); }
  b { font-size: 26px; line-height: 1.25; font-weight: 600; font-variant-numeric: tabular-nums; }
</style>
