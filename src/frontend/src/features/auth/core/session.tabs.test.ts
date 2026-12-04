import { AsyncLocalStorage } from 'node:async_hooks'
import { afterEach, expect, it, vi } from 'vitest'

vi.mock('@shared/api/apiFetch', () => ({ ApiFetchError: class extends Error {
    status: number
    constructor(message: string, init: { status: number }) { super(message); this.status = init.status }
} }))

const tabs = new AsyncLocalStorage<Storage>()
const sessionDescriptor = Object.getOwnPropertyDescriptor(window, 'sessionStorage')!
const channels = new Set<TestChannel>()
class TestChannel {
    private storage = tabs.getStore()!
    private listeners: ((event: { data: unknown }) => void)[] = []
    constructor() { channels.add(this) }
    addEventListener(_type: string, callback: (event: { data: unknown }) => void) { this.listeners.push(callback) }
    postMessage(data: unknown) {
        for (const target of channels) {
            if (target !== this) queueMicrotask(() => tabs.run(target.storage, () => {
                target.listeners.forEach(callback => callback({ data: structuredClone(data) }))
            }))
        }
    }
}
function storage(): Storage {
    const values = new Map<string, string>()
    return { get length() { return values.size }, key: i => [...values.keys()][i] ?? null,
        getItem: key => values.get(key) ?? null, setItem: (key, value) => { values.set(key, value) },
        removeItem: key => { values.delete(key) }, clear: () => values.clear() }
}
const original = { sessionJwt: 'old-jwt', refreshToken: 'old-refresh',
    sessionJwtExpiresAt: new Date(Date.now() - 1000).toISOString(),
    refreshTokenExpiresAt: new Date(Date.now() + 18_000_000).toISOString() }
const rotated = { ...original, sessionJwt: 'new-jwt', refreshToken: 'new-refresh',
    sessionJwtExpiresAt: new Date(Date.now() + 900_000).toISOString() }

afterEach(() => {
    Object.defineProperty(window, 'sessionStorage', sessionDescriptor)
    localStorage.clear()
    channels.clear()
    vi.unstubAllGlobals()
    vi.resetModules()
})

it('shares one refresh between cloned tabs with independent sessionStorage', async () => {
    const firstStorage = storage()
    const secondStorage = storage()
    Object.defineProperty(window, 'sessionStorage', { configurable: true, get: () => tabs.getStore() ?? firstStorage })
    localStorage.clear()
    vi.stubGlobal('BroadcastChannel', TestChannel)
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify(rotated), { status: 200 })))
    let queue = Promise.resolve()
    Object.defineProperty(navigator, 'locks', { configurable: true, value: {
        request: (_name: string, callback: () => Promise<unknown>) => {
            const result = queue.then(callback)
            queue = result.then(() => undefined, () => undefined)
            return result
        },
    } })
    vi.resetModules()
    const first = await tabs.run(firstStorage, () => import('./session'))
    vi.resetModules()
    const second = await tabs.run(secondStorage, () => import('./session'))
    tabs.run(firstStorage, () => first.saveCoreTokens(original, false))
    tabs.run(secondStorage, () => second.saveCoreTokens(original, false))
    try {
        const results = await Promise.all([
            tabs.run(firstStorage, () => first.refreshCore(true)),
            tabs.run(secondStorage, () => second.refreshCore(true)),
        ])
        expect(fetch).toHaveBeenCalledTimes(1)
        expect(results.map(item => item.refreshToken)).toEqual(['new-refresh', 'new-refresh'])
        expect(JSON.parse(firstStorage.getItem('oc_core_session')!).refreshToken).toBe('new-refresh')
        expect(JSON.parse(secondStorage.getItem('oc_core_session')!).refreshToken).toBe('new-refresh')
        expect(localStorage.getItem('oc_core_session')).toBeNull()
    } finally {
        tabs.run(firstStorage, () => first.clearCoreSession())
        tabs.run(secondStorage, () => second.clearCoreSession())
    }
})
