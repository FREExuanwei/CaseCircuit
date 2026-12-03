import { ConfigProvider, theme as antTheme } from 'antd'
import type { ThemeConfig } from 'antd'
import type { PropsWithChildren } from 'react'
import { palettes, useCaseCircuitTheme } from './theme'
import type { Mode } from './theme'

const font = '"Segoe UI Variable Text", "Segoe UI", "Microsoft YaHei UI", "Microsoft YaHei", sans-serif'

function createTheme(mode: Mode): ThemeConfig {
  const c = palettes[mode]
  return {
    algorithm: mode === 'dark' ? antTheme.darkAlgorithm : antTheme.defaultAlgorithm,
    cssVar: { key: 'casecircuit' },
    token: {
      colorPrimary: c.primary, colorPrimaryHover: c.primaryHover, colorInfo: c.accent,
      colorSuccess: c.success, colorWarning: c.warning, colorError: c.danger,
      colorSuccessBg: c.successBg, colorWarningBg: c.warningBg, colorErrorBg: c.dangerBg,
      colorBgBase: c.canvas, colorBgLayout: c.canvas, colorBgContainer: c.panel,
      colorBgElevated: c.raised, colorBgTextHover: c.hover, colorBgTextActive: c.selected,
      colorText: c.text, colorTextSecondary: c.muted, colorTextTertiary: c.quiet,
      colorBorder: c.border, colorBorderSecondary: c.separator, colorSplit: c.separator,
      colorLink: c.accent, colorLinkHover: c.accent, colorTextLightSolid: '#ffffff',
      borderRadius: 8, borderRadiusLG: 12, controlHeight: 36, controlHeightLG: 42,
      fontFamily: font, fontSize: 14, fontSizeHeading1: 36, fontSizeHeading2: 25,
    },
    components: {
      Button: { primaryShadow: 'none', fontWeight: 600, defaultBg: c.raised, defaultBorderColor: c.border },
      Input: { hoverBorderColor: c.focus, activeBorderColor: c.focus, colorBgContainer: c.inset },
      Select: { optionSelectedBg: c.selected, optionActiveBg: c.hover, selectorBg: c.inset },
      Table: { headerBg: c.inset, headerColor: c.muted, rowHoverBg: c.hover, borderColor: c.separator },
      Tabs: { inkBarColor: c.accent, itemSelectedColor: c.accent, itemColor: c.muted, itemHoverColor: c.text },
      Tag: { defaultBg: c.raised, defaultColor: c.muted },
      Card: { headerBg: c.panel, headerHeight: 54, bodyPadding: 24 },
      Modal: { contentBg: c.panel, headerBg: c.panel, footerBg: 'transparent' },
      Drawer: { colorBgElevated: c.panel },
      Empty: { colorTextDescription: c.quiet },
      Skeleton: { gradientFromColor: c.separator, gradientToColor: c.raised },
      Alert: { colorInfoBg: c.selected, colorInfoBorder: c.border, colorErrorBorder: c.border },
      Breadcrumb: { itemColor: c.muted, lastItemColor: c.text, linkColor: c.muted, separatorColor: c.quiet },
      Pagination: { itemBg: c.inset, itemActiveBg: c.selected, itemInputBg: c.inset },
      Menu: { itemBg: c.chrome, itemHoverBg: c.hover, itemSelectedBg: c.selected, itemSelectedColor: c.accent },
      Statistic: { titleFontSize: 13, contentFontSize: 24 },
    },
  }
}

const themes = { dark: createTheme('dark'), light: createTheme('light') }

export function AntWorkspaceTheme({ children }: PropsWithChildren) {
  const { mode } = useCaseCircuitTheme()
  return <ConfigProvider theme={themes[mode]} button={{ autoInsertSpace: false }}>{children}</ConfigProvider>
}
