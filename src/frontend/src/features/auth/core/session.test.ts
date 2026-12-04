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
afterEach(() => { clearCoreSession(); vi.unstubAllGlobals() })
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
    it('does not replay a refresh token after losing its response', async () => {
        const original = tokens('lost')
        saveCoreTokens(original)
        vi.mocked(fetch).mockRejectedValue(new TypeError('Network failed'))
        await expect(refreshCore(true)).rejects.toThrow('Network failed')
        saveCoreTokens(original)
        await expect(refreshCore(true)).rejects.toMatchObject({ status: 401 })
        expect(fetch).toHaveBeenCalledTimes(1)
    })

})
