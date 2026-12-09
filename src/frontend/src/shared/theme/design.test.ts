import { describe, expect, it } from 'vitest'
import { buildAntdTheme } from '@shared/theme/antdTheme'
import { applyTheme } from '@shared/theme/applyTheme'
import { buildTheme } from '@shared/theme/buildTheme'
import { CI_DESIGN_PALETTE } from '@shared/theme/palette/designPalette'
import { createCustomPalette } from '@shared/theme/palette/customPalette'
import { themeRegistry } from '@shared/theme/registry/themeRegistry'
import type { ThemeMode } from '@shared/theme/types'

const buildRegistered = (id: string) => {
    const def = themeRegistry.get(id)
    if (!def) throw new Error(`theme ${id} not registered`)
    return buildTheme(def.palette, def.mode, { fontFamily: def.fontFamily, sidebar: def.sidebar, design: def.design })
}

const cssVars = (mode: ThemeMode, design: boolean) => {
    const palette = createCustomPalette({ primary: '#7a3fb3', accent: '#2f9e8f', neutral: '#303b4a' }, mode)
    applyTheme(buildTheme(palette, mode, design ? { design: CI_DESIGN_PALETTE[mode] } : undefined))
    const style = document.documentElement.style
    const names = Array.from({ length: style.length }, (_, i) => style.item(i)).sort()
    names.forEach(name => style.removeProperty(name))
    return names
}

describe('design theme', () => {
    it('gives the CI themes the mockup palette value for value', () => {
        const light = buildRegistered('ci-light')
        expect(light.color.background.surface).toBe('#ffffff')
        expect(light.color.background.app).toBe('#e6e9ec')
        expect(light.color.action.primary).toBe('#007bff')
        expect(light.color.action.secondarySubtle).toBe('#e2f0f5')
        expect(light.color.border.subtle).toBe('#dde1e5')
        expect(light.color.canvas.bg).toBe('#eef0f2')
        expect(light.color.sidebar.bg).toBe('#2c3d49')
        expect(light.color.sidebar.selectedBg).toBe('#007bff')

        const dark = buildRegistered('ci-dark')
        expect(dark.color.text.onAction).toBe('#06192e')
        expect(dark.color.code.string).toBe('#f0a283')
    })

    it('writes the same CSS variables for design and seed themes in both modes', () => {
        const reference = cssVars('light', true)
        expect(cssVars('dark', true)).toEqual(reference)
        expect(cssVars('light', false)).toEqual(reference)
        expect(cssVars('dark', false)).toEqual(reference)
        expect(reference).toContain('--color-canvas-ring')
        expect(reference).toContain('--color-background-subtle')
    })

    it('keeps seed themes on their own brand while sharing the design shape', () => {
        const palette = createCustomPalette({ primary: '#7a3fb3', accent: '#2f9e8f', neutral: '#303b4a' }, 'light')
        const theme = buildTheme(palette, 'light')
        expect(theme.color.action.primary).toBe(palette.primary[5])
        expect(theme.radius).toEqual({ sm: 4, md: 6, lg: 8 })
        expect(theme.shadow.md).toBe(CI_DESIGN_PALETTE.light.shadow)
    })

    it('gives antd the theme accent and the dark ink on accent fills in dark mode', () => {
        const antd = buildAntdTheme(buildRegistered('ci-dark'), 'dark')
        expect(antd.token?.colorPrimary).toBe('#4da3ff')
        expect(antd.token?.colorTextLightSolid).toBe('#06192e')
        expect(antd.components?.Table?.headerBg).toBe('#212934')
    })
})
