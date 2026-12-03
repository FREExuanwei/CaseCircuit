import { createContext, useContext, useLayoutEffect, useState } from 'react'
import type { PropsWithChildren } from 'react'

const storageKey = 'casecircuit-theme'
export type Mode = 'dark' | 'light'

export const palettes = {
  dark: {
    canvas: '#0b1220', chrome: '#0e1829', panel: '#121e30', inset: '#0e192a',
    raised: '#18273d', border: '#293b54', separator: '#213149', text: '#edf3fd',
    muted: '#a4b5ce', quiet: '#879ab6', accent: '#9abfff', primary: '#316bde',
    primaryHover: '#3976e8', selected: '#1b3256', hover: '#182840', focus: '#93b9ff',
    success: '#6ed8b1', successBg: '#142e30', warning: '#f0ca89', warningBg: '#382c25',
    danger: '#f0a5ae', dangerBg: '#342332', grid: '#263b57', wire: '#547ab1',
    chartStart: '#172c4b', chartEnd: '#102034', shadow: '#050a1470',
  },
  light: {
    canvas: '#ebf1fa', chrome: '#f8fbff', panel: '#ffffff', inset: '#f2f6fc',
    raised: '#ffffff', border: '#ccd9eb', separator: '#dce5f2', text: '#172943',
    muted: '#4e627d', quiet: '#526781', accent: '#2657a9', primary: '#245bc9',
    primaryHover: '#2764d6', selected: '#e2ecff', hover: '#edf3fc', focus: '#2862c0',
    success: '#176b59', successBg: '#e3f4ee', warning: '#775215', warningBg: '#fff3dc',
    danger: '#943845', dangerBg: '#fae9ec', grid: '#ceddf2', wire: '#799ccc',
    chartStart: '#e9f2ff', chartEnd: '#f5f8fe', shadow: '#29467218',
  },
}

const ThemeContext = createContext<{ mode: Mode; toggleTheme: () => void } | null>(null)

function readMode(): Mode {
  try {
    return window.localStorage.getItem(storageKey) === 'light' ? 'light' : 'dark'
  } catch {
    return 'dark'
  }
}

export function useCaseCircuitTheme() {
  const value = useContext(ThemeContext)
  if (!value) throw new Error('CaseCircuitTheme is required.')
  return value
}

export function CaseCircuitTheme({ children }: PropsWithChildren) {
  const [mode, setMode] = useState<Mode>(readMode)

  useLayoutEffect(() => {
    const root = document.documentElement
    root.dataset.theme = mode
    Object.entries(palettes[mode]).forEach(([key, value]) => root.style.setProperty('--cc-' + key, value))
    document.querySelector('meta[name="theme-color"]')?.setAttribute('content', palettes[mode].chrome)
  }, [mode])

  function toggleTheme() {
    const next = mode === 'dark' ? 'light' : 'dark'
    setMode(next)
    try {
      window.localStorage.setItem(storageKey, next)
    } catch {
      // The theme is still usable when browser storage is unavailable.
    }
  }

  return (
    <ThemeContext.Provider value={{ mode, toggleTheme }}>
      {children}
    </ThemeContext.Provider>
  )
}
