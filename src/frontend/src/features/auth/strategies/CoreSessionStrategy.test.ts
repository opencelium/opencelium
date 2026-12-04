import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { errorBus } from '@shared/errors/api/errorBus'
import { CoreSessionStrategy } from './CoreSessionStrategy'
import { clearCoreSession, CORE_SESSION_EVENT, readCoreTokens, saveCoreTokens } from '../core/session'

vi.mock('./PasswordStrategy', () => ({ SessionHydrationError: class extends Error {} }))

beforeEach(() => {
    localStorage.clear()
    sessionStorage.clear()
    vi.stubGlobal('fetch', vi.fn())
    Object.defineProperty(navigator, 'locks', { configurable: true, value: {
        request: async (_name: string, callback: () => unknown) => callback(),
    } })
    saveCoreTokens({ sessionJwt: 'test-jwt', refreshToken: 'test-refresh',
        sessionJwtExpiresAt: new Date(Date.now() + 900_000).toISOString(),
        refreshTokenExpiresAt: new Date(Date.now() + 18_000_000).toISOString() }, true)
})
afterEach(() => { clearCoreSession(); vi.unstubAllGlobals() })

describe('Core logout', () => {
    it.each([204, 401, 500, 'offline'] as const)('finishes intentional logout when Core returns %s', async status => {
        if (status === 'offline') vi.mocked(fetch).mockRejectedValue(new TypeError('Failed to fetch'))
        else vi.mocked(fetch).mockResolvedValue(new Response(null, { status }))
        const events: boolean[] = []
        const listener = (event: Event) => events.push((event as CustomEvent).detail?.intentional === true)
        const errors: string[] = []
        const unsubscribe = errorBus.subscribe(error => errors.push(error.messageKey))
        window.addEventListener(CORE_SESSION_EVENT, listener)
        try {
            await expect(new CoreSessionStrategy().logout()).resolves.toBeUndefined()
            expect(readCoreTokens()).toBeNull()
            expect(events).toEqual([true])
            expect(fetch).toHaveBeenCalledWith('/api/auth/logout', expect.objectContaining({
                method: 'POST', headers: { Authorization: 'Bearer test-refresh' },
            }))
            expect(errors).toEqual(status === 500 || status === 'offline' ? ['logout.failed'] : [])
        } finally {
            unsubscribe()
            window.removeEventListener(CORE_SESSION_EVENT, listener)
        }
    })
})
