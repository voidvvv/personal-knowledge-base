/** 02·19.7 第 1 项（D69）：上传前用 canvas 压缩为 JPEG，最长边 2048px、质量 0.8 起点。 */
export const IMAGE_MAX_EDGE = 2048
export const IMAGE_JPEG_QUALITY = 0.8

export interface CompressImageOptions {
  maxEdge?: number
  quality?: number
}

interface DecodedImage {
  source: CanvasImageSource
  width: number
  height: number
  release: () => void
}

async function decode(file: File): Promise<DecodedImage> {
  if (typeof createImageBitmap === 'function') {
    const bitmap = await createImageBitmap(file)
    return {
      source: bitmap,
      width: bitmap.width,
      height: bitmap.height,
      release: () => bitmap.close(),
    }
  }
  const url = URL.createObjectURL(file)
  const image = new Image()
  await new Promise<void>((resolve, reject) => {
    image.onload = () => resolve()
    image.onerror = () => reject(new Error('图片解码失败'))
    image.src = url
  })
  return {
    source: image,
    width: image.naturalWidth,
    height: image.naturalHeight,
    release: () => URL.revokeObjectURL(url),
  }
}

function jpegName(name: string): string {
  return `${name.replace(/\.[^.]+$/, '')}.jpg`
}

/**
 * 把图片压成 JPEG。压不了（浏览器不支持、解码失败、canvas 不可用）时原样返回，
 * 让服务端仍然有机会按魔数与大小校验；不因为客户端压缩失败就丢掉用户选的图。
 */
export async function compressImage(file: File, options: CompressImageOptions = {}): Promise<File> {
  if (!file.type.startsWith('image/')) {
    return file
  }
  const maxEdge = options.maxEdge ?? IMAGE_MAX_EDGE
  const quality = options.quality ?? IMAGE_JPEG_QUALITY
  let decoded: DecodedImage | null = null
  try {
    decoded = await decode(file)
    const scale = Math.min(1, maxEdge / Math.max(decoded.width, decoded.height))
    const width = Math.max(1, Math.round(decoded.width * scale))
    const height = Math.max(1, Math.round(decoded.height * scale))
    const canvas = document.createElement('canvas')
    canvas.width = width
    canvas.height = height
    const context = canvas.getContext('2d')
    if (context === null) {
      return file
    }
    context.drawImage(decoded.source, 0, 0, width, height)
    const blob = await new Promise<Blob | null>((resolve) => {
      canvas.toBlob(resolve, 'image/jpeg', quality)
    })
    if (blob === null) {
      return file
    }
    return new File([blob], jpegName(file.name), { type: 'image/jpeg', lastModified: file.lastModified })
  } catch {
    return file
  } finally {
    decoded?.release()
  }
}
