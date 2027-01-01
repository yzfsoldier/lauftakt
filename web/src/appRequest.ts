import { tr } from './lang'
/** Anfrage der App, die den Browser mit /app?challenge=…&state=…&device=… öffnet. */
export interface AppRequest { challenge: string; state: string; device: string }

const KEY = 'app-anmeldung'

/** Bleibt gemerkt, weil die Anmeldung beim Anbieter die Seite verlässt und auf der Startseite endet. */
export function appRequest(): AppRequest | null {
  if (location.pathname === '/app') {
    const query = new URLSearchParams(location.search)
    const [challenge, state, device] = [query.get('challenge'), query.get('state'), query.get('device')]
    if (challenge && state) sessionStorage.setItem(KEY, JSON.stringify({ challenge, state, device: device?.slice(0, 40) || tr('deinem Handy', 'your phone'), at: Date.now() }))
    history.replaceState(null, '', '/')
  }
  try {
    const { at, ...request } = JSON.parse(sessionStorage.getItem(KEY) ?? 'null') ?? {}
    // Eine vergessene Anfrage soll nicht bei einer späteren Anmeldung auftauchen.
    if (Date.now() - at < 15 * 60_000) return request
  } catch {
    // unbrauchbarer Eintrag
  }
  sessionStorage.removeItem(KEY)
  return null
}

export const forgetAppRequest = () => sessionStorage.removeItem(KEY)
