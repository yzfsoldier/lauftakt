/** Kleine Navigation über die Adresse, damit Zurück, Neuladen und Lesezeichen funktionieren. */
let path = $state(location.pathname)
let previous = ''
function change(to: string) {
  if (to !== path) previous = path
  path = to
}
addEventListener('popstate', () => change(location.pathname))

export const route = {
  get path() {
    return path
  },
  /** Seite davor, leer nach dem Laden. */
  get previous() {
    return previous
  },
}

export function go(to: string) {
  if (to !== path) history.pushState(null, '', to)
  change(to)
  scrollTo(0, 0)
}

/** Für Links: öffnet innerhalb der Seite, außer in einem neuen Tab oder Fenster. */
export function follow(event: MouseEvent) {
  if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return
  event.preventDefault()
  go((event.currentTarget as HTMLAnchorElement).pathname)
}
