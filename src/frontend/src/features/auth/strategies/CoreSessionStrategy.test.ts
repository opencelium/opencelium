import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { errorBus } from '@shared/errors/api/errorBus'
import { CoreSessionStrategy, loadCoreSession } from './CoreSessionStrategy'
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
afterEach(() => { clearCoreSession(); vi.useRealTimers(); vi.unstubAllGlobals() })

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

describe('Core login responses', () => {
    it('returns a TOTP challenge without storing it as session tokens', async () => {
        clearCoreSession()
        vi.mocked(fetch).mockResolvedValue(new Response(JSON.stringify({ totpChallenge: 'challenge' }), { status: 200 }))
        await expect(new CoreSessionStrategy().login({ email: 'admin', password: 'test' })).resolves.toEqual({ status: 'totp-required', challenge: { mode: 'verify', sessionId: 'challenge' } })
        expect(readCoreTokens()).toBeNull()
        expect(fetch).toHaveBeenCalledTimes(1)
        expect(vi.mocked(fetch).mock.calls[0][0]).toBe('/api/auth')
        expect(JSON.stringify([Object.values(localStorage), Object.values(sessionStorage)])).not.toContain('challenge')
    })
    it('requires secure browser APIs before posting credentials', async () => {
        clearCoreSession()
        vi.stubGlobal('crypto', { getRandomValues: vi.fn() })
        await expect(new CoreSessionStrategy().login({ email: 'admin', password: 'test' })).rejects.toMatchObject({ code: 'secure-context-required' })
        expect(fetch).not.toHaveBeenCalled()
        expect(readCoreTokens()).toBeNull()
    })
})

it('does not rotate twice when background retry recovers bootstrap', async () => {
    vi.useFakeTimers()
    const strategy = new CoreSessionStrategy()
    const rotated = { sessionJwt: 'rotated-jwt', refreshToken: 'rotated-refresh', sessionJwtExpiresAt: new Date(Date.now() + 900_000).toISOString(), refreshTokenExpiresAt: new Date(Date.now() + 18_000_000).toISOString() }
    vi.mocked(fetch).mockResolvedValueOnce(new Response(null, { status: 503 }))
        .mockResolvedValueOnce(new Response(JSON.stringify(rotated), { status: 200 }))
        .mockResolvedValueOnce(new Response(JSON.stringify({ id: 'user', username: 'admin', email: null, tenantId: 'tenant', roles: ['ADMIN'] }), { status: 200 }))
    await expect(strategy.refresh()).rejects.toMatchObject({ status: 503 })
    await vi.advanceTimersByTimeAsync(1000)
    await vi.waitFor(() => expect(readCoreTokens()?.refreshToken).toBe('rotated-refresh'))
    const session = await strategy.refresh()
    expect(session?.user.username).toBe('admin')
    expect(vi.mocked(fetch).mock.calls.map(call => call[0])).toEqual(['/api/auth/refresh', '/api/auth/refresh', '/api/auth/me'])
})

const sessionTokens = () => ({ sessionJwt: 'totp-session-jwt', refreshToken: 'totp-refresh-token',
    sessionJwtExpiresAt: new Date(Date.now() + 900_000).toISOString(),
    refreshTokenExpiresAt: new Date(Date.now() + 18_000_000).toISOString() })
const currentUser = { id: 'core-user', username: 'admin', email: null, tenantId: 'tenant', roles: ['ADMIN'] }
const response = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

describe('Core TOTP login', () => {
    it.each([true, false])('stores tokens and loads /me after verification, remember=%s', async remember => {
        clearCoreSession()
        vi.mocked(fetch).mockResolvedValueOnce(response(sessionTokens())).mockResolvedValueOnce(response(currentUser))
        const session = await new CoreSessionStrategy().validateTotp({ sessionId: 'memory-only-challenge', code: '012345', remember })
        expect(session.user.username).toBe('admin')
        expect(session.normalizedUser.roles).toEqual(['ADMIN'])
        expect(vi.mocked(fetch).mock.calls.map(call => call[0])).toEqual(['/api/auth/totp/login', '/api/auth/me'])
        expect(vi.mocked(fetch).mock.calls[0][1]).toMatchObject({ method: 'POST', body: JSON.stringify({ totpChallenge: 'memory-only-challenge', code: '012345' }) })
        expect(vi.mocked(fetch).mock.calls[0][1]?.headers).not.toHaveProperty('Authorization')
        expect((remember ? localStorage : sessionStorage).getItem('oc_core_session')).not.toBeNull()
        expect((remember ? sessionStorage : localStorage).getItem('oc_core_session')).toBeNull()
        expect(JSON.stringify([Object.values(localStorage), Object.values(sessionStorage)])).not.toContain('memory-only-challenge')
    })
    it('passes a recovery code unchanged to the same endpoint', async () => {
        clearCoreSession()
        vi.mocked(fetch).mockResolvedValueOnce(response(sessionTokens())).mockResolvedValueOnce(response(currentUser))
        await new CoreSessionStrategy().validateTotp({ sessionId: 'challenge', code: 'ABCD-EFGH-1234' })
        expect(vi.mocked(fetch).mock.calls[0][1]?.body).toBe(JSON.stringify({ totpChallenge: 'challenge', code: 'ABCD-EFGH-1234' }))
    })
    it.each([
        [401, 'invalid-totp-code'], [401, 'totp-challenge-ended'], [429, 'totp-blocked'],
        [403, 'user-locked'], [409, 'totp-not-available'],
    ])('preserves the TOTP problem code %s %s without starting a session', async (status, code) => {
        clearCoreSession()
        vi.mocked(fetch).mockResolvedValue(response({ code }, Number(status)))
        await expect(new CoreSessionStrategy().validateTotp({ sessionId: 'challenge', code: '123456' })).rejects.toMatchObject({ status, code })
        expect(readCoreTokens()).toBeNull()
        expect(fetch).toHaveBeenCalledTimes(1)
    })
    it('still starts a normal login session without a challenge', async () => {
        clearCoreSession()
        vi.mocked(fetch).mockResolvedValueOnce(response(sessionTokens())).mockResolvedValueOnce(response(currentUser))
        const result = await new CoreSessionStrategy().login({ email: 'admin', password: 'test', remember: false })
        expect(result.status).toBe('authenticated')
        expect(vi.mocked(fetch).mock.calls[0][0]).toBe('/api/auth')
        expect(readCoreTokens()?.sessionJwt).toBe('totp-session-jwt')
        expect(localStorage.getItem('oc_core_session')).toBeNull()
    })
})

it.each([true, false])('maps /me totpOn=%s into the safe session status', async enabled => {
    vi.mocked(fetch).mockResolvedValue(new Response(JSON.stringify({ id: 'qa', username: 'qa-user', email: null, tenantId: 'self-host-tenant', roles: [], totpOn: enabled }), { status: 200 }))
    expect((await loadCoreSession()).user.totpEnabled).toBe(enabled)
})
