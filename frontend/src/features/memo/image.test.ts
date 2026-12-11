import { afterEach, describe, expect, it, vi } from 'vitest'
import { compressImage } from './image'

const originalToBlob = HTMLCanvasElement.prototype.toBlob

function stubCanvas(getContext: () => unknown, toBlob: (callback: BlobCallback) => void) {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(getContext() as never)
  Object.defineProperty(HTMLCanvasElement.prototype, 'toBlob', {
    configurable: true,
    writable: true,
    value: toBlob,
  })
}

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  Object.defineProperty(HTMLCanvasElement.prototype, 'toBlob', {
    configurable: true,
    writable: true,
    value: originalToBlob,
  })
})

describe('compressImage', () => {
  it('leavesNonImageFilesUntouched', async () => {
    const file = new File(['hello'], 'notes.txt', { type: 'text/plain' })
    expect(await compressImage(file)).toBe(file)
  })

  it('scalesToMaxEdgeAndConvertsToJpeg', async () => {
    const release = vi.fn()
    const drawImage = vi.fn()
    vi.stubGlobal('createImageBitmap', vi.fn().mockResolvedValue({
      width: 4000, height: 2000, close: release,
    }))
    stubCanvas(() => ({ drawImage }), (callback) => callback(new Blob(['jpeg'], { type: 'image/jpeg' })))

    const file = new File(['raw'], 'photo.png', { type: 'image/png' })
    const result = await compressImage(file)

    expect(result.type).toBe('image/jpeg')
    expect(result.name).toBe('photo.jpg')
    expect(drawImage).toHaveBeenCalledWith(expect.anything(), 0, 0, 2048, 1024)
    expect(release).toHaveBeenCalledTimes(1)
  })

  it('returnsOriginalWhenCanvasContextUnavailable', async () => {
    vi.stubGlobal('createImageBitmap', vi.fn().mockResolvedValue({
      width: 10, height: 10, close: vi.fn(),
    }))
    stubCanvas(() => null, vi.fn())
    const file = new File(['raw'], 'photo.png', { type: 'image/png' })
    expect(await compressImage(file)).toBe(file)
  })

  it('returnsOriginalWhenToBlobProducesNothing', async () => {
    vi.stubGlobal('createImageBitmap', vi.fn().mockResolvedValue({
      width: 10, height: 10, close: vi.fn(),
    }))
    stubCanvas(() => ({ drawImage: vi.fn() }), (callback) => callback(null))
    const file = new File(['raw'], 'photo.png', { type: 'image/png' })
    expect(await compressImage(file)).toBe(file)
  })

  it('returnsOriginalWhenDecodeFails', async () => {
    vi.stubGlobal('createImageBitmap', vi.fn().mockRejectedValue(new Error('decode failed')))
    const file = new File(['raw'], 'photo.png', { type: 'image/png' })
    expect(await compressImage(file)).toBe(file)
  })

  it('fallsBackToImageElementWhenCreateImageBitmapMissing', async () => {
    const revoke = vi.fn()
    vi.stubGlobal('createImageBitmap', undefined)
    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:mock'),
      revokeObjectURL: revoke,
    })
    class FakeImage {
      naturalWidth = 100
      naturalHeight = 50
      onload: (() => void) | null = null
      onerror: (() => void) | null = null
      set src(_value: string) {
        queueMicrotask(() => this.onload?.())
      }
    }
    vi.stubGlobal('Image', FakeImage)
    stubCanvas(() => ({ drawImage: vi.fn() }), (callback) => callback(new Blob(['jpeg'], { type: 'image/jpeg' })))

    const file = new File(['raw'], 'photo.png', { type: 'image/png' })
    const result = await compressImage(file)

    expect(result.type).toBe('image/jpeg')
    expect(revoke).toHaveBeenCalledWith('blob:mock')
  })

  it('returnsOriginalWhenImageElementFails', async () => {
    vi.stubGlobal('createImageBitmap', undefined)
    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:mock'),
      revokeObjectURL: vi.fn(),
    })
    class BrokenImage {
      naturalWidth = 0
      naturalHeight = 0
      onload: (() => void) | null = null
      onerror: (() => void) | null = null
      set src(_value: string) {
        queueMicrotask(() => this.onerror?.())
      }
    }
    vi.stubGlobal('Image', BrokenImage)
    stubCanvas(() => ({ drawImage: vi.fn() }), (callback) => callback(new Blob(['jpeg'], { type: 'image/jpeg' })))

    const file = new File(['raw'], 'photo.png', { type: 'image/png' })
    expect(await compressImage(file)).toBe(file)
  })
})
