import { ApiFetchError } from '@shared/api/apiFetch'
import type { ConfigItem, Connector, Proxy, ValidationIssue, ValuesPatch } from './types'
export function problem(error: unknown): { code: string; keys: string[]; errors: ValidationIssue[]; missing: string[]; address?: string } {
    const body = error instanceof ApiFetchError ? error.body as { keys?: string[]; errors?: ValidationIssue[]; missing?: string[]; address?: string } | undefined : undefined
    return { code: error instanceof ApiFetchError ? error.code ?? 'request-failed' : 'request-failed', keys: body?.keys ?? [], errors: body?.errors ?? [], missing: body?.missing ?? [], address: body?.address }
}
export type ValuesDraft = { values: Record<string, string>; removed: string[]; tls: boolean; proxy: Proxy; acceptAddresses: boolean }
export function valuesDraft(value?: Connector): ValuesDraft {
    return { values: Object.fromEntries(Object.entries(value?.values ?? {}).filter(([, text]) => text !== '****')), removed: [], tls: value?.tlsCertificateCheck ?? true, proxy: { ...(value?.proxy ?? { mode: 'inherit' }), password: undefined }, acceptAddresses: false }
}
export function valuesPatch(original: Connector, draft: ValuesDraft, items: ConfigItem[]): ValuesPatch {
    const values: Record<string, string | null> = {}
    for (const item of items.filter(item => item.access !== 'private')) {
        if (draft.removed.includes(item.name)) values[item.name] = null
        else {
            const text = draft.values[item.name]
            if (text && text !== '****' && text !== original.values[item.name]) values[item.name] = text
        }
    }
    const patch: ValuesPatch = {}
    if (Object.keys(values).length) patch.values = values
    if (draft.tls !== original.tlsCertificateCheck) patch.tlsCertificateCheck = draft.tls
    const proxy = cleanProxy(draft.proxy)
    const previous = { ...original.proxy }; delete previous.password
    if (JSON.stringify(proxy) !== JSON.stringify(previous)) patch.proxy = proxy
    if (draft.acceptAddresses) patch.acceptAddresses = true
    return patch
}
export function cleanProxy(proxy: Proxy): Proxy {
    return proxy.mode === 'own' ? { mode: 'own', url: proxy.url ?? '', ...(proxy.username ? { username: proxy.username } : {}), ...(proxy.password && proxy.password !== '****' ? { password: proxy.password } : {}) } : { mode: proxy.mode }
}
