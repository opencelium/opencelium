import {ConfigProvider, message, notification} from 'antd'
import type {ThemeConfig} from 'antd'
import {useTheme} from "@shared/theme/hooks/useTheme.tsx";
import {buildAntdTheme} from "@shared/theme/antdTheme";
import {createTheme, ThemeProvider} from "@mui/material";
import {useEffect, useMemo, type ReactNode} from "react";

message.config({
    top: 50,
    duration: 3,
    maxCount: 3,
});

// Error notifications stack below the 50px top bar instead of over it. Their lifetime
// is decided per call (see showApiError), not here.
notification.config({
    placement: 'topRight',
    top: 60,
    maxCount: 3,
});

export const ThemeBridge = ({ children }: { children: ReactNode }) => {
    const { theme, themeMode } = useTheme()

    const muiTheme = useMemo(() => createTheme({
        palette: {
            mode: themeMode,

            primary: {
                main: theme.color.action.primary,
            },
            secondary: {
                main: theme.color.action.secondary,
            },
            success: {
                main: theme.color.status.success.fg,
            },
            warning: {
                main: theme.color.status.warning.fg,
            },
            error: {
                main: theme.color.status.error.fg,
            },
            info: {
                main: theme.color.status.info.fg,
            },

            background: {
                default: theme.color.background.app,
                paper: theme.color.background.surface,
            },

            text: {
                primary: theme.color.text.primary,
                secondary: theme.color.text.secondary,
                disabled: theme.color.text.disabled,
            },

            divider: theme.color.border.default,
        },

        typography: {
            fontFamily: theme.typography.fontFamily.body,
        },

        shape: {
            borderRadius: theme.radius.md,
        },

        components: {
            MuiOutlinedInput: {
                styleOverrides: {
                    root: { backgroundColor: theme.color.background.input },
                },
            },
            MuiFilledInput: {
                styleOverrides: {
                    root: {
                        backgroundColor: theme.color.background.input,
                        '&:hover': { backgroundColor: theme.color.background.input },
                        '&.Mui-focused': { backgroundColor: theme.color.background.input },
                    },
                },
            },
        },
    }), [theme, themeMode]);

    const antdThemeConfig = useMemo<ThemeConfig>(() => buildAntdTheme(theme, themeMode), [theme, themeMode]);

    // antd's static message/notification render in their own root and can't read this
    // ConfigProvider, so they'd stay light while the app is dark. The global config is
    // the only channel that reaches them — keep it in step with the active theme.
    useEffect(() => {
        ConfigProvider.config({ theme: antdThemeConfig });
    }, [antdThemeConfig]);

    return (
        <ConfigProvider theme={antdThemeConfig}>
            <ThemeProvider theme={muiTheme}>
                {children}
            </ThemeProvider>
        </ConfigProvider>
    );
}
