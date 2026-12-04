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
const channel = typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel('oc-core-tokens') : undefined
const digest = async (token: string) => Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(token))), byte => byte.toString(16).padStart(2, '0')).join('')
const consumedKey = (fingerprint: string) => `oc_core_consumed_${fingerprint}`
channel?.addEventListener('message', event => {
    const message = event.data as { type: string; fingerprint?: string; tokens?: CoreTokens }
    const current = readCoreTokens()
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
    window.dispatchEvent(new CustomEvent(CORE_SESSION_EVENT, { detail: { intentional } }))
}
export function saveCoreTokens(tokens: CoreTokens, remember = localStorage.getItem(KEY) !== null) {
    const target = remember ? localStorage : sessionStorage
    const other = remember ? sessionStorage : localStorage
    other.removeItem(KEY)
    target.setItem(KEY, JSON.stringify(tokens))
    scheduleRefresh(tokens)
    window.dispatchEvent(new Event(CORE_SESSION_EVENT))
}
function scheduleRefresh(tokens: CoreTokens) {
    clearTimeout(timer)
    timer = setTimeout(() => { void refreshCore().catch(() => undefined) },
        Math.max(1000, Date.parse(tokens.sessionJwtExpiresAt) - Date.now() - 30_000))
}
export async function coreRaw<T>(path: string, token?: string, method = 'GET', body?: unknown): Promise<T> {
    const response = await fetch(`/api${path}`, {
        method,
        headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}),
            ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) },
        ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
        signal: AbortSignal.timeout(30_000),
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
        const tokens = readCoreTokens()
        if (!tokens) throw new ApiFetchError('Session ended', { status: 401 })
        if (tokens.refreshToken !== observed || (!force && Date.parse(tokens.sessionJwtExpiresAt) > Date.now() + 30_000)) {
            scheduleRefresh(tokens)
            return tokens
        }
        for (let index = localStorage.length - 1; index >= 0; index--) {
            const key = localStorage.key(index)
            if (key?.startsWith('oc_core_consumed_') && Date.parse(localStorage.getItem(key) ?? '') < Date.now()) localStorage.removeItem(key)
        }
        const fingerprint = await digest(tokens.refreshToken)
        if (localStorage.getItem(consumedKey(fingerprint))) {
            await new Promise(resolve => setTimeout(resolve, 100))
            const updated = readCoreTokens()
            if (updated && updated.refreshToken !== tokens.refreshToken) return updated
            clearCoreSession()
            throw new ApiFetchError('Session ended', { status: 401 })
        }
        localStorage.setItem(consumedKey(fingerprint), tokens.refreshTokenExpiresAt)
        try {
            const next = await coreRaw<CoreTokens>('/auth/refresh', tokens.refreshToken, 'POST')
            if (readCoreTokens()?.refreshToken === tokens.refreshToken) {
                saveCoreTokens(next)
                channel?.postMessage({ type: 'rotated', fingerprint, tokens: next })
            }
            else throw new ApiFetchError('Session ended', { status: 401 })
            return next
        } catch (error) {
            clearCoreSession()
            throw error
        }
    }
    pending = (navigator.locks ? navigator.locks.request('oc-core-refresh', run) :
        Promise.reject(new Error('This browser needs Web Locks for safe session refresh')))
        .finally(() => { pending = undefined })
    return pending!
}
export async function coreRequest<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
    const tokens = await refreshCore()
    try { return await coreRaw<T>(path, tokens.sessionJwt, method, body) }
    catch (error) {
        if (!(error instanceof ApiFetchError) || error.status !== 401) throw error
        if (path === '/auth/me') { clearCoreSession(); throw error }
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
