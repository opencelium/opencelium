import { FastColor } from '@ant-design/fast-color'
import { ANT_NEUTRAL } from '@shared/theme/palette/antPalette'
import { CI_DESIGN_PALETTE, DESIGN_MONO_FONT, type DesignPalette } from '@shared/theme/palette/designPalette'
import type { ColorScale, Palette } from '@shared/theme/palette/types'
import type { SidebarTokens, StatusTokens, ThemeTokens } from '@shared/theme/tokens'
import type { ThemeMode } from '@shared/theme/types'

export type ThemeFontFamily = {
    body: string
    mono?: string
}

export type SidebarSeed = {
    bg: string
}

export type BuildThemeOptions = {
    fontFamily?: ThemeFontFamily
    sidebar?: SidebarSeed
    /** Finished design values that replace the ones derived from the palette (the CI themes). */
    design?: DesignPalette
}

// antd Alert/Tag convention: scale[5] text tone, scale[0] tinted background, scale[2] border
const statusTokens = (scale: ColorScale): StatusTokens => ({
    fg: scale[5],
    bg: scale[0],
    border: scale[2],
})

/**
 * The sidebar can carry its own surface color (e.g. a brand-dark rail on a
 * light theme). Without a seed it simply follows the theme surface; with one,
 * all foreground/hover/selection tones are derived from the seed's darkness
 * so any background stays readable.
 */
function sidebarTokens(palette: Palette, mode: ThemeMode, seed?: SidebarSeed): SidebarTokens {
    const n = palette.neutral
    if (!seed) {
        const isDarkMode = mode === 'dark'
        return {
            bg: isDarkMode ? n[11] : n[0],
            fg: isDarkMode ? n[4] : n[10],
            fgSubtle: isDarkMode ? n[5] : n[7],
            hover: isDarkMode ? n[9] : n[1],
            selectedBg: palette.primary[0],
            selectedFg: palette.primary[5],
            border: isDarkMode ? n[9] : n[3],
        }
    }

    const bg = new FastColor(seed.bg)
    const isDark = bg.isDark()
    return {
        bg: seed.bg,
        fg: isDark ? n[0] : n[10],
        fgSubtle: isDark ? bg.mix(n[0], 60).toHexString() : bg.mix(n[12], 55).toHexString(),
        hover: isDark ? bg.lighten(7).toHexString() : bg.darken(5).toHexString(),
        selectedBg: isDark ? palette.primary[5] : palette.primary[0],
        selectedFg: isDark ? n[0] : palette.primary[5],
        border: isDark ? bg.lighten(9).toHexString() : bg.darken(9).toHexString(),
    }
}

/**
 * The design's shape: corner radii, type sizes and spacing are the same for every
 * theme; shadows, the modal scrim and code colours carry no brand and are borrowed
 * from the design palette of the same mode.
 */
function sharedTokens(mode: ThemeMode, fontFamily?: ThemeFontFamily): Pick<ThemeTokens, 'typography' | 'spacing' | 'radius' | 'shadow'> {
    const d = CI_DESIGN_PALETTE[mode]
    return {
        typography: {
            fontFamily: {
                body: fontFamily?.body ?? 'Inter, system-ui, sans-serif',
                mono: fontFamily?.mono ?? DESIGN_MONO_FONT,
            },
            fontSize: {
                sm: '12px',
                md: '13px',
                lg: '15px',
            },
            fontWeight: {
                regular: 400,
                medium: 500,
                bold: 600,
            },
        },
        spacing: {
            xs: 4,
            sm: 8,
            md: 16,
            lg: 24,
        },
        radius: {
            sm: 4,
            md: 6,
            lg: 8,
        },
        shadow: {
            sm: d.shadowSmall,
            md: d.shadow,
            lg: d.shadow,
        },
    }
}

const codeTokens = (d: DesignPalette): ThemeTokens['color']['code'] => ({
    string: d.codeString,
    keyword: d.codeKeyword,
    number: d.codeNumber,
    key: d.codeKey,
})

/** A theme whose every colour role is given by the design palette (the CI themes). */
function designTheme(palette: Palette, mode: ThemeMode, d: DesignPalette, options?: BuildThemeOptions): ThemeTokens {
    const status = (fg: string, bg: string): StatusTokens => ({ fg, bg, border: fg })
    return {
        color: {
            text: {
                primary: d.fg,
                secondary: d.muted,
                disabled: d.faint,
                inverted: d.surface,
                onAction: d.accentFg,
            },
            background: {
                app: d.page,
                page: d.page,
                surface: d.surface,
                elevated: d.surface,
                input: d.surface,
                hover: d.surface2,
                subtle: d.surface3,
                disabled: d.surface3,
                scrim: d.scrim,
            },
            border: {
                subtle: d.line,
                default: d.lineStrong,
                strong: d.edge,
            },
            action: {
                primary: d.accent,
                primaryHover: d.accentHover,
                primaryActive: d.accentActive,
                primarySubtle: d.accentWeak,
                secondary: d.teal,
                secondarySubtle: d.tealWeak,
                danger: d.err,
                dangerHover: d.errHover,
            },
            status: {
                success: status(d.ok, d.okWeak),
                warning: status(d.warn, d.warnWeak),
                error: status(d.err, d.errWeak),
                info: status(d.accent, d.accentWeak),
            },
            sidebar: {
                ...sidebarTokens(palette, mode, { bg: d.side }),
                fg: d.sideFg,
                selectedBg: d.sideAct,
                selectedFg: d.sideActFg,
            },
            canvas: { bg: d.canvas, grid: d.grid, edge: d.edge, ring: d.ring },
            code: codeTokens(d),
        },
        ...sharedTokens(mode, options?.fontFamily),
    }
}

/**
 * Layer 2 of the theme model: maps a brand palette onto semantic tokens.
 * Neutral indices follow antd's text/background alphas (e.g. light text
 * rgba(0,0,0,0.88) ≈ neutral[10], secondary 0.65 ≈ neutral[7]).
 */
export function buildTheme(palette: Palette, mode: ThemeMode, options?: BuildThemeOptions): ThemeTokens {
    if (options?.design) return designTheme(palette, mode, options.design, options)
    const { fontFamily, sidebar } = options ?? {}
    const n = palette.neutral
    const isDark = mode === 'dark'

    return {
        color: {
            text: {
                primary: isDark ? n[4] : n[10],
                secondary: isDark ? n[5] : n[7],
                disabled: isDark ? n[8] : n[5],
                inverted: isDark ? n[12] : n[0],
                onAction: n[0],
            },
            background: {
                app: isDark ? n[12] : n[2],
                page: isDark ? n[12] : n[2],
                surface: isDark ? n[11] : n[0],
                elevated: isDark ? n[10] : n[0],
                // Light: untinted pure white so fields read crisply against a
                // (possibly brand-tinted) surface. Dark: same as surface — dark
                // controls separate via border, not fill.
                input: isDark ? n[11] : ANT_NEUTRAL[0],
                hover: isDark ? n[9] : n[1],
                subtle: isDark ? n[10] : n[3],
                disabled: isDark ? n[9] : n[3],
                scrim: CI_DESIGN_PALETTE[mode].scrim,
            },
            border: {
                subtle: isDark ? n[9] : n[3],
                default: isDark ? n[8] : n[4],
                strong: isDark ? n[7] : n[5],
            },
            action: {
                primary: palette.primary[5],
                primaryHover: palette.primary[4],
                primaryActive: palette.primary[6],
                primarySubtle: palette.primary[0],
                secondary: palette.accent[5],
                secondarySubtle: palette.accent[0],
                danger: palette.error[5],
                dangerHover: palette.error[4],
            },
            status: {
                success: statusTokens(palette.success),
                warning: statusTokens(palette.warning),
                error: statusTokens(palette.error),
                info: statusTokens(palette.info),
            },
            sidebar: sidebarTokens(palette, mode, sidebar),
            canvas: {
                bg: isDark ? n[12] : n[1],
                grid: isDark ? n[9] : n[4],
                edge: isDark ? n[7] : n[5],
                ring: isDark ? n[8] : n[4],
            },
            code: codeTokens(CI_DESIGN_PALETTE[mode]),
        },
        ...sharedTokens(mode, fontFamily),
    }
}
