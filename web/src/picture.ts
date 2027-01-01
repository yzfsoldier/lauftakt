import { tr } from './lang'

/** Wie Pictures.SIZE im Server. */
const SIZE = 512
/** Wie Photo.MAX_SIDE in handy/kern. */
const MAX_SIDE = 2048

/** Profilbild: schneidet quadratisch aus der Mitte zu. */
export const prepare = (file: File) =>
  redraw(file, (source) => {
    const side = Math.min(source.width, source.height)
    return { width: SIZE, height: SIZE, from: [(source.width - side) / 2, (source.height - side) / 2, side, side] }
  })

/** Bild zu einem Lauf: behält den Ausschnitt und verkleinert nur, was zu groß ist. */
export const shrink = (file: File) =>
  redraw(file, (source) => {
    const scale = Math.min(1, MAX_SIDE / Math.max(source.width, source.height))
    return { width: Math.max(1, Math.round(source.width * scale)), height: Math.max(1, Math.round(source.height * scale)), from: [0, 0, source.width, source.height] }
  })

/** Speichert neu als JPEG. Angaben wie der Aufnahmeort verlassen den Browser so nicht. */
async function redraw(file: File, plan: (source: ImageBitmap) => { width: number; height: number; from: [number, number, number, number] }): Promise<Blob> {
  let source: ImageBitmap
  try {
    source = await createImageBitmap(file)
  } catch {
    throw new Error(tr('Dieses Bild kann der Browser nicht lesen. Bitte nimm ein JPEG, PNG oder WebP.', 'The browser cannot read this picture. Please use a JPEG, PNG or WebP.'))
  }
  const { width, height, from } = plan(source)
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const context = canvas.getContext('2d')!
  context.fillStyle = '#fff'
  context.fillRect(0, 0, width, height)
  context.imageSmoothingQuality = 'high'
  context.drawImage(source, ...from, 0, 0, width, height)
  source.close()
  return new Promise((done, fail) => canvas.toBlob((blob) => (blob ? done(blob) : fail(new Error(tr('Das Bild ließ sich nicht umwandeln.', 'The picture could not be converted.')))), 'image/jpeg', 0.9))
}
