import { invokersApi } from './api'
const cache = new Map<string, Promise<Blob>>()
export function clearInvokerIcons() { cache.clear() }
export async function loadInvokerIcon(scope: string, key: string, fingerprint: string): Promise<Blob> {
    const cacheKey = JSON.stringify([scope, key, fingerprint])
    let pending = cache.get(cacheKey)
    if (!pending) {
        pending = invokersApi.icon(key).then(response => response.blob())
        cache.set(cacheKey, pending)
        void pending.catch(() => { if (cache.get(cacheKey) === pending) cache.delete(cacheKey) })
        if (cache.size > 128) cache.delete(cache.keys().next().value!)
    }
    return pending
}
