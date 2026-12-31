export interface Status { version: string; setupNeeded: boolean }
export interface User { name: string; admin: boolean; timezone: string }
export interface Device { id: number; name: string; createdAt: number; lastSeen: number; current: boolean }

/** Die Meldung ist für den Nutzer bestimmt. */
export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message)
  }
}

export async function api<T = void>(method: 'GET' | 'POST' | 'DELETE', path: string, body?: unknown): Promise<T> {
  let answer: Response
  try {
    answer = await fetch(`/api${path}`, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new ApiError(0, 'Der Server ist nicht erreichbar.')
  }
  if (answer.status === 204) return undefined as T
  const content = await answer.json().catch(() => null)
  if (!answer.ok || content === null) {
    throw new ApiError(answer.status, content?.error ?? `Der Server meldet Fehler ${answer.status}.`)
  }
  return content
}

export const message = (error: unknown) => (error instanceof Error ? error.message : String(error))
