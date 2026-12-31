/** Kleine Navigation über die Adresse, damit Zurück, Neuladen und Lesezeichen funktionieren. */
let path = $state(location.pathname)
addEventListener('popstate', () => (path = location.pathname))

export const route = {
  get path() {
    return path
  },
}

export function go(to: string) {
  if (to !== path) history.pushState(null, '', to)
  path = to
  scrollTo(0, 0)
}

/** Für Links: öffnet innerhalb der Seite, außer in einem neuen Tab oder Fenster. */
export function follow(event: MouseEvent) {
  if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return
  event.preventDefault()
  go((event.currentTarget as HTMLAnchorElement).pathname)
}
