import { afterEach, expect, it, vi } from 'vitest'
import { cleanup, render } from '@testing-library/react'
import type { ReactNode } from 'react'
import { runtimeConfig } from '@shared/config/runtimeConfig'

const mocks = vi.hoisted(() => ({ authenticated: true, version: vi.fn(() => ({})) }))
vi.mock('@features/auth/useAuth', () => ({ useAuth: () => ({ isAuthenticated: mocks.authenticated }) }))
vi.mock('@entities/updateAssistant/api/updateAssistantApi', () => ({ useGetAppVersionQuery: mocks.version }))
vi.mock('@shared/i18n/hooks/useI18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('react-i18next', () => ({ Trans: ({ children }: { children: ReactNode }) => <>{children}</> }))
vi.mock('@shared/theme/hooks/useTheme.tsx', () => ({ useTheme: () => ({ theme: { color: { border: { default: '' } } } }) }))
vi.mock('@app/hooks/useBreakpoints.tsx', () => ({ useBreakpoints: () => ({ isMobile: false }) }))
vi.mock('@shared/ui/primitives/Typography', () => ({ Typography: ({ children }: { children: ReactNode }) => <>{children}</> }))
vi.mock('@shared/ui/primitives/IconButton', () => ({ IconButton: () => null }))
vi.mock('@shared/ui/primitives/Tooltip', () => ({ Tooltip: ({ children }: { children: ReactNode }) => <>{children}</> }))
import { AppFooter } from './AppFooter'

afterEach(() => { cleanup(); mocks.version.mockClear(); runtimeConfig.authBackend = 'legacy' })
it.each([
    ['core', true, true], ['core', false, true], ['legacy', true, false], ['legacy', false, true],
] as const)('uses the legacy version endpoint only when appropriate: %s, authenticated=%s', (backend, authenticated, skip) => {
    runtimeConfig.authBackend = backend
    mocks.authenticated = authenticated
    render(<AppFooter />)
    expect(mocks.version).toHaveBeenCalledWith(undefined, { skip })
})
