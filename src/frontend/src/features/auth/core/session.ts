import { ApiFetchError } from '@shared/api/apiFetch'

export type CoreTokens = {
    sessionJwt: string
    sessionJwtExpiresAt: string
    refreshToken: string
    refreshTokenExpiresAt: string
}
const KEY = 'oc_core_session'
export const CORE_SESSION_EVENT = 'oc-core-session'
let pending: Promise<CoreTokens> | undefined
let timer: ReturnType<typeof setTimeout> | undefined
let retryAttempt = 0
let retryAt = 0
let retryError: unknown
let deadline: { token: string; at: number } | undefined
type StoredTokens = CoreTokens & { receivedAt?: number; lifetimeMs?: number }
export function requireCoreBrowserSupport() {
    if (!navigator.locks || !globalThis.crypto?.subtle) {
        throw new ApiFetchError('HTTPS or localhost is required', { status: 0, code: 'secure-context-required' })
    }
}
function lifetime(tokens: CoreTokens): number {
    const fallback = Math.max(0, Date.parse(tokens.sessionJwtExpiresAt) - Date.now())
    try {
        const payload = tokens.sessionJwt.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
        const { iat, exp } = JSON.parse(atob(payload)) as { iat: number; exp: number }
        if (Number.isFinite(iat) && Number.isFinite(exp) && exp > iat) return (exp - iat) * 1000
    } catch { return fallback }
    return fallback
}
function refreshDeadline(tokens: StoredTokens): number {
    if (deadline?.token !== tokens.sessionJwt) {
        const elapsed = tokens.receivedAt === undefined ? 0 : Math.max(0, Date.now() - tokens.receivedAt)
        deadline = { token: tokens.sessionJwt, at: performance.now() + (tokens.lifetimeMs ?? lifetime(tokens)) - elapsed - 30_000 }
    }
    return deadline.at
}
function scheduleRetry(observed: string) {
    clearTimeout(timer)
    const delay = Math.min(60_000, 1000 * 2 ** Math.min(retryAttempt++, 6))
    retryAt = performance.now() + delay
    timer = setTimeout(() => { void refreshCore(true, observed).catch(() => undefined) }, delay)
}
const channel = typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel('oc-core-tokens') : undefined
const digest = async (token: string) => Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(token))), byte => byte.toString(16).padStart(2, '0')).join('')
const consumedKey = (fingerprint: string) => `oc_core_consumed_${fingerprint}`
const REFRESH_TIMEOUT_MS = 30_000
// A marker only blocks other tabs while its refresh request can still be running. A tab that is closed or reloaded
// mid-request leaves it behind; once it expires the next refresh asks the server, which answers 401 if the token was used.
const CONSUMED_TTL_MS = REFRESH_TIMEOUT_MS + 5_000
channel?.addEventListener('message', event => {
    const message = event.data as { type: string; fingerprint?: string; tokens?: CoreTokens }
    const current = readCoreTokens()
    if (!globalThis.crypto?.subtle) return
    if (message.type === 'rotated' && current && message.tokens) {
        void digest(current.refreshToken).then(fingerprint => {
            if (fingerprint === message.fingerprint && readCoreTokens()?.refreshToken === current.refreshToken) saveCoreTokens(message.tokens!)
        })
    }
})

export function readCoreTokens(): CoreTokens | null {
    const raw = localStorage.getItem(KEY) ?? sessionStorage.getItem(KEY)
    try { return raw ? JSON.parse(raw) as CoreTokens : null } catch { return null }
}
export function clearCoreSession(intentional = false) {
    localStorage.removeItem(KEY)
    sessionStorage.removeItem(KEY)
    clearTimeout(timer)
    retryAttempt = 0; retryAt = 0; retryError = undefined; deadline = undefined
    window.dispatchEvent(new CustomEvent(CORE_SESSION_EVENT, { detail: { intentional } }))
}
export function saveCoreTokens(tokens: CoreTokens, remember = localStorage.getItem(KEY) !== null) {
    const target = remember ? localStorage : sessionStorage
    const other = remember ? sessionStorage : localStorage
    other.removeItem(KEY)
    target.setItem(KEY, JSON.stringify({ ...tokens, receivedAt: (tokens as StoredTokens).receivedAt ?? Date.now(), lifetimeMs: (tokens as StoredTokens).lifetimeMs ?? lifetime(tokens) }))
    retryAttempt = 0; retryAt = 0; retryError = undefined
    scheduleRefresh(tokens)
    window.dispatchEvent(new Event(CORE_SESSION_EVENT))
}
function scheduleRefresh(tokens: CoreTokens) {
    if (retryAt > performance.now()) return
    clearTimeout(timer)
    timer = setTimeout(() => { void refreshCore(true, tokens.refreshToken).catch(() => undefined) },
        Math.max(1000, Math.ceil(refreshDeadline(tokens) - performance.now())))
}
export async function coreRaw<T>(path: string, token?: string, method = 'GET', body?: unknown, timeoutMs = 30_000): Promise<T> {
    const response = await fetch(`/api${path}`, {
        method,
        headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}),
            ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) },
        ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
        signal: AbortSignal.timeout(timeoutMs),
    })
    const data: unknown = response.status === 204 ? null : await response.json().catch(() => null)
    if (!response.ok) {
        const problem = data as { code?: string } | null
        throw new ApiFetchError('Core request failed', { status: response.status, code: problem?.code, body: data })
    }
    return data as T
}
export function refreshCore(force = false, observed = readCoreTokens()?.refreshToken): Promise<CoreTokens> {
    if (pending) return pending
    const run = async () => {
        requireCoreBrowserSupport()
        const tokens = readCoreTokens()
        if (!tokens) throw new ApiFetchError('Session ended', { status: 401 })
        if (tokens.refreshToken !== observed || (!force && refreshDeadline(tokens) > performance.now())) {
            scheduleRefresh(tokens)
            return tokens
        }
        if (performance.now() < retryAt) throw retryError
        for (let index = localStorage.length - 1; index >= 0; index--) {
            const key = localStorage.key(index)
            if (key?.startsWith('oc_core_consumed_') && Date.parse(localStorage.getItem(key) ?? '') < Date.now()) localStorage.removeItem(key)
        }
        const fingerprint = await digest(tokens.refreshToken)
        if (localStorage.getItem(consumedKey(fingerprint))) {
            await new Promise(resolve => setTimeout(resolve, 100))
            const updated = readCoreTokens()
            if (updated && updated.refreshToken !== tokens.refreshToken) return updated
            retryError = new ApiFetchError('Refresh is pending in another tab', { status: 409 })
            scheduleRetry(tokens.refreshToken)
            throw retryError
        }
        localStorage.setItem(consumedKey(fingerprint), new Date(Date.now() + CONSUMED_TTL_MS).toISOString())
        try {
            const next = await coreRaw<CoreTokens>('/auth/refresh', tokens.refreshToken, 'POST', undefined, REFRESH_TIMEOUT_MS)
            if (readCoreTokens()?.refreshToken === tokens.refreshToken) {
                saveCoreTokens(next)
                channel?.postMessage({ type: 'rotated', fingerprint, tokens: readCoreTokens() })
            }
            else throw new ApiFetchError('Session ended', { status: 401 })
            return next
        } catch (error) {
            if (error instanceof ApiFetchError && error.status === 401) clearCoreSession()
            else {
                localStorage.removeItem(consumedKey(fingerprint))
                if (readCoreTokens()?.refreshToken === tokens.refreshToken) { retryError = error; scheduleRetry(tokens.refreshToken) }
            }
            throw error
        }
    }
    pending = (navigator.locks ? (async () => await navigator.locks.request('oc-core-refresh', run))() :
        Promise.reject(new ApiFetchError('HTTPS or localhost is required', { status: 0, code: 'secure-context-required' })))
        .finally(() => { pending = undefined })
    return pending!
}
export async function coreRequest<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
    const tokens = await refreshCore()
    try { return await coreRaw<T>(path, tokens.sessionJwt, method, body) }
    catch (error) {
        if (!(error instanceof ApiFetchError) || error.status !== 401) throw error
        if (path === '/auth/me' || error.code === 'session-ended') { clearCoreSession(); throw error }
        const next = await refreshCore(true, tokens.refreshToken)
        try { return await coreRaw<T>(path, next.sessionJwt, method, body) }
        catch (retryError) {
            if (retryError instanceof ApiFetchError && retryError.status === 401) clearCoreSession()
            throw retryError
        }
    }
}
window.addEventListener('storage', event => {
    if (event.key !== KEY) return
    const tokens = readCoreTokens()
    if (tokens) scheduleRefresh(tokens)
    else clearTimeout(timer)
    window.dispatchEvent(new Event(CORE_SESSION_EVENT))
})
