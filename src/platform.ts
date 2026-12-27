export type RuntimePlatform = 'ios' | 'android' | 'macos' | 'windows' | 'linux' | 'unknown'

function detectPlatform(): RuntimePlatform {
  if (typeof navigator === 'undefined') return 'unknown'

  const userAgent = navigator.userAgent || ''
  const touchPoints = typeof navigator.maxTouchPoints === 'number' ? navigator.maxTouchPoints : 0
  if (/iPhone|iPad|iPod/i.test(userAgent) || (/Macintosh/i.test(userAgent) && touchPoints > 1)) {
    return 'ios'
  }
  if (/Android/i.test(userAgent)) return 'android'
  if (/Macintosh|Mac OS X/i.test(userAgent)) return 'macos'
  if (/Windows/i.test(userAgent)) return 'windows'
  if (/Linux/i.test(userAgent)) return 'linux'
  return 'unknown'
}

export const runtimePlatform = detectPlatform()
export const isIOS = runtimePlatform === 'ios'
export const isAndroid = runtimePlatform === 'android'
export const isMobile = isIOS || isAndroid
export const isMacOS = runtimePlatform === 'macos'
export const isWindows = runtimePlatform === 'windows'

if (typeof document !== 'undefined') {
  const root = document.documentElement
  root.classList.toggle('platform-ios', isIOS)
  root.classList.toggle('platform-android', isAndroid)
  root.classList.toggle('platform-mobile', isMobile)
  root.classList.toggle('platform-macos', isMacOS)
  root.classList.toggle('platform-windows', isWindows)
  root.dataset.platform = runtimePlatform
}
