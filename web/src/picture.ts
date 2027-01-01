import { tr } from './lang'

/** Wie Pictures.SIZE im Server. */
const SIZE = 512

/** Schneidet quadratisch aus der Mitte zu und speichert neu. Angaben wie der Aufnahmeort verlassen den Browser so nicht. */
export async function prepare(file: File): Promise<Blob> {
  let source: ImageBitmap
  try {
    source = await createImageBitmap(file)
  } catch {
    throw new Error(tr('Dieses Bild kann der Browser nicht lesen. Bitte nimm ein JPEG, PNG oder WebP.', 'The browser cannot read this picture. Please use a JPEG, PNG or WebP.'))
  }
  const side = Math.min(source.width, source.height)
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = SIZE
  const context = canvas.getContext('2d')!
  context.fillStyle = '#fff'
  context.fillRect(0, 0, SIZE, SIZE)
  context.imageSmoothingQuality = 'high'
  context.drawImage(source, (source.width - side) / 2, (source.height - side) / 2, side, side, 0, 0, SIZE, SIZE)
  source.close()
  return new Promise((done, fail) => canvas.toBlob((blob) => (blob ? done(blob) : fail(new Error(tr('Das Bild ließ sich nicht umwandeln.', 'The picture could not be converted.')))), 'image/jpeg', 0.9))
}
