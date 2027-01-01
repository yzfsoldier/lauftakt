<script lang="ts">
  import { tr } from './lang'

  let { first = $bindable(), last = $bindable() }: { first: string; last: string } = $props()
</script>

<label>{tr('Vorname (freiwillig)', 'First name (optional)')} <input bind:value={first} name="given-name" autocomplete="given-name" maxlength="60" /></label>
<label>{tr('Nachname (freiwillig)', 'Last name (optional)')} <input bind:value={last} name="family-name" autocomplete="family-name" maxlength="60" /></label>
