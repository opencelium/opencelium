import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
vi.mock('@shared/api/apiFetch', () => ({ ApiFetchError: class extends Error { status: number; code?: string; body?: unknown; constructor(message: string, init: { status: number; code?: string; body?: unknown }) { super(message); this.status = init.status; this.code = init.code; this.body = init.body } } }))
import { coreRequest, coreRaw, readCoreTokens, saveCoreTokens, clearCoreSession, refreshCore } from './session'
const tokens = (suffix: string, expiry = Date.now() + 900_000) => ({ sessionJwt: `jwt-${suffix}`, sessionJwtExpiresAt: new Date(expiry).toISOString(), refreshToken: `refresh-${suffix}`, refreshTokenExpiresAt: new Date(Date.now() + 18_000_000).toISOString() })
const json = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status, headers: { 'Content-Type': 'application/json' } })
beforeEach(() => {
    localStorage.clear(); sessionStorage.clear()
    Object.defineProperty(navigator, 'locks', { configurable: true, value: { request: async (_name: string, callback: () => unknown) => callback() } })
    vi.stubGlobal('fetch', vi.fn())
})
afterEach(() => { clearCoreSession(); vi.useRealTimers(); vi.restoreAllMocks(); vi.unstubAllGlobals() })
describe('Core sessions', () => {
    it('respects session-only persistence', () => {
        saveCoreTokens(tokens('a'), false)
        expect(localStorage.getItem('oc_core_session')).toBeNull()
        expect(readCoreTokens()?.refreshToken).toBe('refresh-a')
    })
    it('coalesces simultaneous refreshes and replaces both tokens', async () => {
        saveCoreTokens(tokens('old', Date.now() - 1000))
        vi.mocked(fetch).mockResolvedValue(json(tokens('new')))
        const result = await Promise.all([refreshCore(true), refreshCore(true), refreshCore(true)])
        expect(fetch).toHaveBeenCalledTimes(1)
        expect(result.every(item => item.refreshToken === 'refresh-new')).toBe(true)
        expect(readCoreTokens()?.sessionJwt).toBe('jwt-new')
    })
    it('uses another tab rotation rather than sending an old token', async () => {
        saveCoreTokens(tokens('new'))
        const next = await refreshCore(true, 'refresh-old')
        expect(next.refreshToken).toBe('refresh-new')
        expect(fetch).not.toHaveBeenCalled()
    })
    it('clears ended sessions on an empty 401 response', async () => {
        saveCoreTokens(tokens('old'))
        vi.mocked(fetch).mockResolvedValue(new Response(null, { status: 401 }))
        await expect(refreshCore(true)).rejects.toMatchObject({ status: 401 })
        expect(readCoreTokens()).toBeNull()
    })
    it('clears an explicitly ended session without replaying a profile mutation', async () => {
        saveCoreTokens(tokens('old'))
        vi.mocked(fetch).mockResolvedValue(json({ code: 'session-ended' }, 401))
        await expect(coreRequest('/auth/totp/confirm', 'POST', { code: '123456' })).rejects.toMatchObject({ status: 401, code: 'session-ended' })
        expect(readCoreTokens()).toBeNull()
        expect(fetch).toHaveBeenCalledTimes(1)
    })
    it('retries a protected call once with a rotated session JWT', async () => {
        saveCoreTokens(tokens('old'))
        vi.mocked(fetch).mockResolvedValueOnce(new Response(null, { status: 401 })).mockResolvedValueOnce(json(tokens('new'))).mockResolvedValueOnce(json({ ok: true }))
        expect(await coreRequest('/settings')).toEqual({ ok: true })
        expect(fetch).toHaveBeenCalledTimes(3)
        expect(vi.mocked(fetch).mock.calls[1][1]?.headers).toMatchObject({ Authorization: 'Bearer refresh-old' })
        expect(vi.mocked(fetch).mock.calls[2][1]?.headers).toMatchObject({ Authorization: 'Bearer jwt-new' })
    })
    it('keeps problem codes and validation fields without matching detail text', async () => {
        vi.mocked(fetch).mockResolvedValue(json({ code: 'invalid-settings', detail: 'irrelevant', errors: [{ key: 'broker.port', problem: 'out of range' }] }, 400))
        await expect(coreRaw('/settings')).rejects.toMatchObject({ code: 'invalid-settings', body: { errors: [{ key: 'broker.port', problem: 'out of range' }] } })
    })
    it('serializes remembered-session refreshes from separate module instances', async () => {
        let queue = Promise.resolve()
        Object.defineProperty(navigator, 'locks', { configurable: true, value: {
            request: (_name: string, callback: () => Promise<unknown>) => {
                const result = queue.then(callback)
                queue = result.then(() => undefined, () => undefined)
                return result
            },
        } })
        saveCoreTokens(tokens('old', Date.now() - 1000))
        vi.mocked(fetch).mockResolvedValue(json(tokens('new')))
        vi.resetModules()
        const otherTab = await import('./session')
        await Promise.all([refreshCore(true), otherTab.refreshCore(true)])
        expect(fetch).toHaveBeenCalledTimes(1)
        expect(otherTab.readCoreTokens()?.refreshToken).toBe('refresh-new')
        otherTab.clearCoreSession()
    })
    it.each(['network', 'timeout', 'server'])('preserves tokens and retries with backoff after a %s failure', async failure => {
        vi.useFakeTimers()
        vi.spyOn(crypto.subtle, 'digest').mockResolvedValue(new ArrayBuffer(32))
        const original = tokens('retry')
        saveCoreTokens(original)
        const response = () => failure === 'server'
            ? Promise.resolve(json({ code: 'unavailable' }, 503))
            : Promise.reject(failure === 'timeout' ? new DOMException('Timed out', 'TimeoutError') : new TypeError('Network failed'))
        vi.mocked(fetch).mockImplementation(response)
        await expect(refreshCore(true)).rejects.toBeDefined()
        expect(readCoreTokens()?.refreshToken).toBe(original.refreshToken)
        expect(Object.keys(localStorage).some(key => key.startsWith('oc_core_consumed_'))).toBe(false)
        await vi.advanceTimersByTimeAsync(999)
        expect(fetch).toHaveBeenCalledTimes(1)
        await vi.advanceTimersByTimeAsync(1)
        expect(fetch).toHaveBeenCalledTimes(2)
        await vi.advanceTimersByTimeAsync(1999)
        expect(fetch).toHaveBeenCalledTimes(2)
        vi.mocked(fetch).mockResolvedValue(json(tokens('recovered')))
        await vi.advanceTimersByTimeAsync(1)
        await vi.waitFor(() => expect(fetch).toHaveBeenCalledTimes(3))
        await vi.waitFor(() => expect(readCoreTokens()?.refreshToken).toBe('refresh-recovered'))
    })
    it('uses JWT lifetime even when the client clock is ahead or jumps forward', async () => {
        vi.useFakeTimers()
        vi.spyOn(crypto.subtle, 'digest').mockResolvedValue(new ArrayBuffer(32))
        const issued = 1_700_000_000
        const jwt = `header.${btoa(JSON.stringify({ iat: issued, exp: issued + 900 }))}.signature`
        saveCoreTokens({ ...tokens('clock'), sessionJwt: jwt, sessionJwtExpiresAt: new Date((issued + 900) * 1000).toISOString() })
        vi.mocked(fetch).mockResolvedValue(json(tokens('rotated')))
        vi.setSystemTime(Date.now() + 86_400_000)
        await vi.advanceTimersByTimeAsync(869_999)
        expect(fetch).not.toHaveBeenCalled()
        await vi.advanceTimersByTimeAsync(1)
        await vi.waitFor(() => expect(fetch).toHaveBeenCalledTimes(1))
        await vi.waitFor(() => expect(readCoreTokens()?.refreshToken).toBe('refresh-rotated'))
    })
    it('reports unavailable secure browser APIs without deleting tokens', async () => {
        saveCoreTokens(tokens('http'))
        Object.defineProperty(navigator, 'locks', { configurable: true, value: undefined })
        await expect(refreshCore(true)).rejects.toMatchObject({ code: 'secure-context-required' })
        expect(readCoreTokens()?.refreshToken).toBe('refresh-http')
        expect(fetch).not.toHaveBeenCalled()
    })
    it('lets a consumed marker expire after the request timeout, not the refresh-token lifetime', async () => {
        saveCoreTokens(tokens('slow'))
        let markerExpiry = ''
        vi.mocked(fetch).mockImplementation(async () => {
            markerExpiry = Object.entries(localStorage).find(([key]) => key.startsWith('oc_core_consumed_'))?.[1] ?? ''
            return json(tokens('next'))
        })
        await refreshCore(true)
        expect(Date.parse(markerExpiry) - Date.now()).toBeLessThanOrEqual(35_000)
    })
    it('asks the server once a marker left by a closed tab expires, and logs out if the token was used', async () => {
        saveCoreTokens(tokens('orphan'))
        const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode('refresh-orphan')))
        const fingerprint = Array.from(hash, byte => byte.toString(16).padStart(2, '0')).join('')
        localStorage.setItem(`oc_core_consumed_${fingerprint}`, new Date(Date.now() - 1).toISOString())
        vi.mocked(fetch).mockResolvedValue(new Response(null, { status: 401 }))
        await expect(refreshCore(true)).rejects.toMatchObject({ status: 401 })
        expect(fetch).toHaveBeenCalledTimes(1)
        expect(readCoreTokens()).toBeNull()
    })

})

it('does not rotate again when another tab recovers a failed refresh before backoff expires', async () => {
    vi.useFakeTimers()
    vi.spyOn(crypto.subtle, 'digest').mockResolvedValue(new ArrayBuffer(32))
    saveCoreTokens(tokens('old'), true)
    vi.mocked(fetch).mockResolvedValueOnce(json({}, 503))
    await expect(refreshCore(true)).rejects.toMatchObject({ status: 503 })
    localStorage.setItem('oc_core_session', JSON.stringify(tokens('other-tab')))
    window.dispatchEvent(new StorageEvent('storage', { key: 'oc_core_session' }))
    await vi.advanceTimersByTimeAsync(1000)
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(readCoreTokens()?.refreshToken).toBe('refresh-other-tab')
})
