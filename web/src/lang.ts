/**
 * Sprache der Oberfläche. Jeder Text steht mit `tr` in beiden Sprachen nebeneinander, so kann keine Übersetzung fehlen.
 * Die Wahl liegt in einem Cookie, damit auch der Server seine Meldungen, Mails und KI-Berichte danach richtet (Languages.kt).
 */
export type Language = 'de' | 'en'
export const LANGUAGES: [Language, string][] = [['de', 'Deutsch'], ['en', 'English']]

const known = (tag: string | undefined) => LANGUAGES.find(([code]) => tag?.toLowerCase().split('-')[0] === code)?.[0]

/** Null, wenn die Sprache des Browsers gilt. */
export const chosen = known(/(?:^|; )sprache=([^;]*)/.exec(document.cookie)?.[1]) ?? null
const browser = navigator.languages.map(known).find((code) => code) ?? 'en'
export const language: Language = chosen ?? browser

/** Für Zahlen und Datum. Britisches Englisch: Tag vor Monat und 24 Stunden. */
export const locale = language === 'en' ? 'en-GB' : 'de-DE'
document.documentElement.lang = language

export const tr = (de: string, en: string) => (language === 'en' ? en : de)

/** Lädt die Seite neu, weil auch schon geholte Texte vom Server wechseln müssen. */
export function choose(code: Language | null) {
  const secure = location.protocol === 'https:' ? '; Secure' : ''
  document.cookie = `sprache=${code ?? ''}; Path=/; Max-Age=${code ? 400 * 24 * 3600 : 0}; SameSite=Lax${secure}`
  location.reload()
}
