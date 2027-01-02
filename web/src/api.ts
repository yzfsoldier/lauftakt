import { tr } from './lang'
/** [oidc] ist der Name des Anbieters, etwa Authentik; null, wenn es keinen gibt. */
export interface Status { version: string; setupNeeded: boolean; passwordLogin: boolean; oidc: string | null; mail: boolean; registration: boolean }
export interface OwnLogin { hasPassword: boolean; linked: boolean; email: string | null }
export interface ManagedUser {
  id: number; name: string; admin: boolean; locked: boolean; self: boolean; createdAt: number; lastSeen: number | null; devices: number
  bytes: number; hasPassword: boolean; linked: boolean; email: string | null; firstName: string; lastName: string
}
export interface Administration {
  users: ManagedUser[]; invites: { id: number; createdBy: string; expiresAt: number; email: string | null }[]; log: { at: number; actor: string; action: string }[]
  freeBytes: number; passwordLogin: boolean; canDisablePasswords: boolean
  /** Letzte nächtliche Kopie der Datenbank. */
  backupAt: number | null
}
/** [name] ist der Benutzername zum Anmelden; Vor- und Nachname sind leer, wenn nicht angegeben. */
export interface User { name: string; admin: boolean; timezone: string; firstName: string; lastName: string; /** Wechselt mit jedem neuen Profilbild, 0 ohne. */ picture: number; privacy: Privacy; /** Leer ohne. */ bio: string }
export type Audience = 'everyone' | 'followers' | 'me'
export interface Privacy { runs: Audience; /** Jeder darf folgen, sonst nur nach Zustimmung. */ open: boolean; /** Wer das Profilbild sieht. */ picture: Audience; bio: Audience }
/** So wird jemand angesprochen. */
export const shown = (user: { name: string; firstName: string }) => user.firstName || user.name
export interface Device { id: number; name: string; createdAt: number; lastSeen: number; current: boolean }

/** Ohne [url] ist der Lauf nicht geteilt. */
export interface ShareLink { url: string | null; hideEnds: boolean; /** Ablauf des Links. */ until: number | null; /** So lange gilt ein neuer. */ hours: number }
export interface ShareRow { run: RunRow; url: string; hideEnds: boolean; until: number }
/** Was jemand ohne Konto sieht. */
export interface SharedRun { run: Run; timezone: string; map: MapSource | null }

export interface RunRow {
  id: number; name: string; distanceM: number; durationMs: number; pace: number; symbol: string | null; hasRoute: boolean
  weather: WeatherBadge | null; note: string | null; likes: number; /** Mein Like ist dabei, nur bei Läufen anderer. */ liked: boolean
  /** Strecke für die Karte in der Liste, leer ohne. Siehe route.ts. */ route: string
}

/** [sky] ist das Symbol, null bei unbekanntem Wetter. */
export interface WeatherBadge { temperature: number; description: string; sky: string | null; day: boolean }
export interface Weather {
  badge: WeatherBadge; apparent: number; humidity: number; precipitation: number; wind: number; gusts: number
  windOrigin: string | null; against: number | null; behind: number | null
}
export interface ReportState {
  available: boolean; working: boolean; error: string | null
  report: { summary: string; points: { title: string; text: string }[]; suggestions: { text: string; reason: string }[]; model: string; unknownNumbers: string[] } | null
}
/** Null heißt: noch nicht festgelegt, beim Speichern unverändert. */
/** [distanceM] enthält [startM], was schon vor Lauftakt gelaufen war. */
export interface Shoe { id: string; model: string; size: string; startM: number; distanceM: number; runs: number; active: boolean }
export interface RunShoe { id: string; label: string }
export interface TrainingValues { goal: string | null; pace: number | null; cadence: number | null; reports: boolean }

type Series = (number | null)[]

/** Verlauf des Laufs, je Messwert eine Liste; gleiche Stellen gehören zusammen. */
export interface Course {
  distanceM: number[]; pace: Series; targetPace: Series; heartRate: Series; altitudeM: Series; slope: Series
  latitude: Series; longitude: Series; contactMs: Series; oscillationCm: Series; stepM: Series
}

export interface Rating { effort: number | null; effortLabel: string | null; feeling: string | null; symbol: string | null; level: number | null; note: string }

export interface NewRecord { kind: string; meters: number | null; value: number; previous: number; /** Inzwischen überboten. */ beaten: boolean }
export interface Photo { id: string; /** Beschreibung, leer ohne. */ caption: string }

export interface Run {
  id: number; name: string; distanceM: number; durationMs: number; pace: number; cadence: number | null; heartRate: number | null
  maxHeartRate: number | null; ascentM: number | null; descentM: number | null; calories: number | null; powerW: number | null
  trainingEffect: number | null; targetPace: number | null; onTarget: number | null; tooFast: number | null; tolerance: number
  firstHalfPace: number; secondHalfPace: number; pauses: number; pausedMs: number; contactMs: number | null
  oscillationCm: number | null; stepM: number | null; splits: { label: string; pace: number }[]; rating: Rating | null; weather: Weather | null; course: Course; shoe: RunShoe | null
  /** Name ohne eigenen, null in geteilten Läufen. */ automatic: string | null
  photos: Photo[]; /** Damals neue Rekorde, leer in geteilten Läufen. */ records: NewRecord[]
  /** Wem der Lauf gefällt, als Satz. Nur beim eigenen, sonst leer. */ likedBy: string
}

export interface Summary {
  runs: number; distanceM: number; durationMs: number; pace: number | null; onTarget: number | null; heartRate: number | null; ascentM: number | null
}
export interface Bucket { label: string; name: string; summary: Summary }
export interface RunningRecord { kind: string; meters: number | null; value: number; date: string; runId: number | null }
/** [recent]: die letzten Wochen mit oder ohne Lauf, diese zuletzt. */
export interface Streak { weeks: number; unit: string; hint: string; record: string; recent: boolean[] }
export interface Stats {
  title: string; summary: Summary; weeks: number; previous: string; previousDistanceM: number | null; hasEarlier: boolean
  buckets: Bucket[]; records: RunningRecord[]; streak: Streak
}
export interface Week { label: string; distanceM: number; /** Beim Ablesen, mit Zeit und Höhenmetern. */ text: string }
/** Die laufende Woche steht zuletzt. */
export interface Weekly { weeks: Week[]; hint: string; ranges: number[] }
export interface CalendarDay { day: number; /** Mit Wochentag und Zahl der Läufe. */ name: string; today: boolean; runs: RunRow[] }
/** [blanks]: leere Felder vor dem Ersten. */
export interface Calendar { title: string; summary: string; weekdays: string[]; blanks: number; days: CalendarDay[]; hasEarlier: boolean }
export interface MapSource { url: string; attribution: string; attributionUrl: string; dark: boolean; /** Die Kacheln sind hell, erst die Seite kehrt sie um. */ invert: boolean }
export interface ImportResult { added: number; completed: number; known: number; unreadable: number; otherSports: number; ratings: number; trashed: number }
/** Ein anderes Konto aus meiner Sicht, siehe PersonAnswer im Server. */
export interface Person {
  id: number; name: string; username: string; /** Folgen geht ohne Zustimmung. */ open: boolean; following: boolean; /** Ich habe angefragt. */ requested: boolean
  followsMe: boolean; /** Möchte mir folgen. */ asksMe: boolean; /** Ich darf die Läufe sehen. */ visible: boolean
  /** Wechselt mit jedem neuen Profilbild; 0 ohne oder wenn ich es nicht sehen darf. */ picture: number
  /** Leer ohne oder wenn ich sie nicht lesen darf. */ bio: string
}
export interface People { requests: Person[]; /** Auch offene Anfragen. */ following: Person[]; followers: Person[] }
export interface PersonRuns { person: Person; /** Null, wenn ich sie nicht sehen darf. */ runs: RunRow[] | null; timezone: string }
/** Likes eines fremden Laufs. */
export interface Likes { count: number; mine: boolean }
/** [person] ist null bei eigenen Läufen. */
export interface FeedEntry { person: Person | null; run: RunRow; timezone: string }
/** [next] holt die älteren Läufe, null ohne. */
export interface Feed { entries: FeedEntry[]; next: number | null }
export interface SeenRun { person: Person; run: Run; timezone: string; likes: Likes }
export type Notice = 'off' | 'app' | 'email' | 'both'
/** [blocked]: weshalb keine Mails gehen, sonst null. */
export interface Notices { follow: Notice; address: string | null; blocked: 'server' | 'address' | 'password' | null }
export interface TrashRow { run: RunRow; deletedAt: number; until: number }

/** Die Meldung ist für den Nutzer bestimmt. */
export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message)
  }
}

export async function api<T = void>(method: 'GET' | 'POST' | 'DELETE', path: string, body?: unknown): Promise<T> {
  const file = body instanceof Blob
  let answer: Response
  try {
    answer = await fetch(`/api${path}`, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': file ? 'application/octet-stream' : 'application/json' },
      body: body === undefined ? undefined : file ? body : JSON.stringify(body),
    })
  } catch {
    throw new ApiError(0, tr('Der Server ist nicht erreichbar.', 'The server cannot be reached.'))
  }
  if (answer.status === 204) return undefined as T
  const content = await answer.json().catch(() => null)
  if (!answer.ok || content === null) {
    // Diese Antwort kommt meist nicht vom Server selbst, sondern vom Reverse Proxy davor.
    if (answer.status === 413) throw new ApiError(413, tr('Die Datei ist zu groß. Vielleicht begrenzt dein Reverse Proxy die Größe von Uploads.', 'The file is too large. Your reverse proxy may limit the size of uploads.'))
    throw new ApiError(answer.status, content?.error ?? tr(`Der Server meldet Fehler ${answer.status}.`, `The server reports error ${answer.status}.`))
  }
  return content
}

export const message = (error: unknown) => (error instanceof Error ? error.message : String(error))
