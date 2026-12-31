import { ApiError, message } from './api'

/** Führt eine Anfrage aus. Ist die Sitzung zu Ende, geht es zur Anmeldung, andere Fehler landen in [fail]. */
export type Load = (action: () => Promise<void>, fail: (text: string) => void) => Promise<void>

export const loader = (leave: () => void): Load => async (action, fail) => {
  try {
    await action()
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) leave()
    else fail(message(e))
  }
}
