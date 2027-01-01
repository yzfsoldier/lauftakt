<script lang="ts">
  import { tr } from './lang'
  import { api, type Audience, type Privacy, type User } from './api'
  import type { Load } from './session'

  // Dasselbe wie in der App in PrivacySettings.kt. Jede Auswahl gilt sofort.
  let { user, load, onchange }: { user: User; load: Load; onchange: (user: User) => void } = $props()
  const audiences: [Audience, string, string][] = [
    ['everyone', tr('Alle', 'Everyone'), tr('Jeder mit einem Konto auf diesem Server', 'Anyone with an account on this server')],
    ['followers', tr('Follower', 'Followers'), tr('Nur wer dir folgt', 'Only people who follow you')],
    ['me', tr('Nur ich', 'Only me'), tr('Niemand sonst, auch keine Follower', 'Nobody else, not even followers')],
  ]
  const types: [boolean, string, string][] = [
    [true, tr('Offenes Konto', 'Open account'), tr('Jeder kann dir sofort folgen, auch wer schon angefragt hat', 'Anyone can follow you right away, including those who have already asked')],
    [false, tr('Privates Konto', 'Private account'), tr('Du musst jede Anfrage annehmen', 'You have to approve every request')],
  ]
  let busy = $state(false)
  let error = $state('')
  // Zählt hoch, damit die Auswahl nach einem Fehler wieder den gespeicherten Stand zeigt.
  let round = $state(0)

  async function save(change: Partial<Privacy>) {
    busy = true
    error = ''
    await load(async () => onchange(await api<User>('POST', '/me/privacy', change)), (text) => (error = text))
    busy = false
    round++
  }
</script>

<section class="panel">
  <h2>{tr('Privatsphäre', 'Privacy')}</h2>
  <p class="soft">{tr('Wer deine Läufe sehen darf, sieht Strecke, Werte und Bilder. Bewertung, Notizen und KI-Berichte siehst immer nur du.', 'Anyone who may see your runs sees the route, values and pictures. Only you ever see ratings, notes and AI reports.')}</p>
  {#key round}
    <fieldset disabled={busy}>
      <legend>{tr('Wer kann meine Läufe sehen?', 'Who can see my runs?')}</legend>
      {#each audiences as [key, title, hint] (key)}
        <label><input type="radio" name="audience" checked={user.privacy.runs === key} onchange={() => save({ runs: key })} /><span>{title}<small>{hint}</small></span></label>
      {/each}
    </fieldset>
    <fieldset disabled={busy}>
      <legend>{tr('Wer kann mein Profilbild sehen?', 'Who can see my profile picture?')}</legend>
      {#each audiences as [key, title, hint] (key)}
        <label><input type="radio" name="picture" checked={user.privacy.picture === key} onchange={() => save({ picture: key })} /><span>{title}<small>{hint}</small></span></label>
      {/each}
    </fieldset>
    <p class="soft">{tr('Alle anderen sehen den ersten Buchstaben deines Vornamens.', 'Everyone else sees the first letter of your first name.')}</p>
    <fieldset disabled={busy}>
      <legend>{tr('Wer kann meine Bio lesen?', 'Who can read my bio?')}</legend>
      {#each audiences as [key, title, hint] (key)}
        <label><input type="radio" name="bio" checked={user.privacy.bio === key} onchange={() => save({ bio: key })} /><span>{title}<small>{hint}</small></span></label>
      {/each}
    </fieldset>
    <fieldset disabled={busy}>
      <legend>{tr('Wer darf mir folgen?', 'Who can follow me?')}</legend>
      {#each types as [open, title, hint] (open)}
        <label><input type="radio" name="account" checked={user.privacy.open === open} onchange={() => save({ open })} /><span>{title}<small>{hint}</small></span></label>
      {/each}
    </fieldset>
  {/key}
  {#if user.privacy.open && user.privacy.runs === 'followers'}
    <p role="status">{tr('Dein Konto ist offen: Jeder kann dir folgen und dann deine Läufe sehen, ohne dass du zustimmst.', 'Your account is open: anyone can follow you and then see your runs without your approval.')}</p>
  {/if}
  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <p class="soft">{tr('Links, mit denen du einzelne Läufe teilst, funktionieren unabhängig davon.', 'Links you use to share single runs work regardless of this.')}</p>
</section>

<style>
  fieldset { display: grid; gap: 12px; margin: 0; padding: 0; border: 0; }
  legend { margin-bottom: 12px; padding: 0; font-weight: 600; }
  label { display: flex; align-items: center; gap: 12px; cursor: pointer; }
  input { flex: none; width: 20px; height: 20px; min-height: 0; margin: 0; padding: 0; accent-color: var(--accent); }
  small { display: block; }
</style>
