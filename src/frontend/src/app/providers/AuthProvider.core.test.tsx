import { act, cleanup, render, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({ dispatch: vi.fn(), refresh: vi.fn().mockResolvedValue(null) }))
vi.mock('@shared/lib/storeHooks.ts', () => ({ useAppDispatch: () => mocks.dispatch }))
vi.mock('@shared/config/runtimeConfig', () => ({ runtimeConfig: { authBackend: 'core' } }))
vi.mock('@features/auth/resolveAuthStrategy.ts', () => ({ resolveAuthStrategy: () => ({ refresh: mocks.refresh }) }))
vi.mock('@features/auth/AuthService.ts', () => ({ AuthService: class { refresh = mocks.refresh } }))
import { AuthProvider } from './AuthProvider'
import { clearCoreSession, saveCoreTokens } from '@features/auth/core/session'
import { authActions } from '@entities/auth/model/authSlice'

afterEach(() => { cleanup(); clearCoreSession(); vi.useRealTimers(); mocks.refresh.mockReset().mockResolvedValue(null); localStorage.clear(); sessionStorage.clear(); mocks.dispatch.mockClear() })

it('preserves intentional Core logout in the Redux event handler', async () => {
    render(<AuthProvider><div>Application</div></AuthProvider>)
    await waitFor(() => expect(mocks.dispatch).toHaveBeenCalledWith(authActions.clearSession()))
    mocks.dispatch.mockClear()
    clearCoreSession(true)
    expect(mocks.dispatch).toHaveBeenLastCalledWith(authActions.clearSession({ intentional: true }))
    clearCoreSession()
    expect(mocks.dispatch).toHaveBeenLastCalledWith(authActions.clearSession({ intentional: false }))
})

it('keeps bootstrap pending and retries after a temporary refresh failure', async () => {
    vi.useFakeTimers()
    const session = { accessToken: 'jwt', user: {}, normalizedUser: { roles: [], permissions: [] } }
    saveCoreTokens({ sessionJwt: 'jwt', refreshToken: 'refresh', sessionJwtExpiresAt: new Date(Date.now() + 900_000).toISOString(), refreshTokenExpiresAt: new Date(Date.now() + 18_000_000).toISOString() })
    mocks.refresh.mockRejectedValueOnce(new TypeError('Offline')).mockResolvedValueOnce(session)
    render(<AuthProvider><div>Application</div></AuthProvider>)
    await act(async () => { await Promise.resolve() })
    expect(mocks.dispatch).not.toHaveBeenCalledWith(authActions.clearSession())
    await act(async () => { await vi.advanceTimersByTimeAsync(1000) })
    expect(mocks.dispatch).toHaveBeenCalledWith(authActions.setSession(session as never))
})
