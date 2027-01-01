<script lang="ts">
  import { tr } from './lang'
  import type { Person } from './api'

  let { person, busy, onclick }: { person: Person; busy: boolean; onclick: () => void } = $props()
</script>

<!-- Folgen, Anfragen oder beides beenden. -->
<button class={person.following || person.requested ? undefined : 'main'} {onclick} disabled={busy}>
  {person.following ? tr('Nicht mehr folgen', 'Unfollow') : person.requested ? tr('Anfrage zurückziehen', 'Withdraw request') : person.open ? tr('Folgen', 'Follow') : tr('Folgen anfragen', 'Request to follow')}
</button>
