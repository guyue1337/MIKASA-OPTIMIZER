export type RuntimePlatform = 'macos' | 'windows' | 'linux' | 'unknown'

function detectPlatform(): RuntimePlatform {
  if (typeof navigator === 'undefined') return 'unknown'

  const userAgent = navigator.userAgent || ''
  if (/Macintosh|Mac OS X/i.test(userAgent)) return 'macos'
  if (/Windows/i.test(userAgent)) return 'windows'
  if (/Linux/i.test(userAgent)) return 'linux'
  return 'unknown'
}

export const runtimePlatform = detectPlatform()
export const isMacOS = runtimePlatform === 'macos'
export const isWindows = runtimePlatform === 'windows'

if (typeof document !== 'undefined') {
  const root = document.documentElement
  root.classList.toggle('platform-macos', isMacOS)
  root.classList.toggle('platform-windows', isWindows)
  root.dataset.platform = runtimePlatform
}
