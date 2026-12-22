import { invokerRequest as request } from '@entities/coreInvokers/api'
import { ApiFetchError } from '@shared/api/apiFetch'
import type { AccessChange, AccessView, ConnectorItem, CreateBody, Revision, TestResult, ValuesPatch } from './types'
const path = (key: string) => `/connectors/${encodeURIComponent(key)}`
const json = (method: string, body: unknown, etag?: string): RequestInit => ({ method, headers: { 'Content-Type': method === 'PATCH' ? 'application/merge-patch+json' : 'application/json', ...(etag ? { 'If-Match': etag } : {}) }, body: JSON.stringify(body) })
async function revision(response: Response): Promise<Revision> {
    const etag = response.headers.get('ETag')
    if (!etag) throw new ApiFetchError('Missing revision', { status: 428, code: 'revision-required' })
    return { value: await response.json(), etag }
}
function required(etag: string) {
    if (!etag || etag === '*') throw new ApiFetchError('Missing revision', { status: 428, code: 'revision-required' })
    return etag
}
export const connectorsApi = {
    list: async (all = false): Promise<ConnectorItem[]> => (await request(`/connectors${all ? '?all=true' : ''}`)).json(),
    read: async (key: string) => revision(await request(path(key))),
    create: async (body: CreateBody) => revision(await request('/connectors', json('POST', body))),
    patch: async (key: string, body: { name?: string; description?: string | null; timeoutSeconds?: number | null }, etag: string) => revision(await request(path(key), json('PATCH', body, required(etag)))),
    values: async (key: string, body: ValuesPatch, etag: string) => revision(await request(`${path(key)}/values`, json('PATCH', body, required(etag)))),
    test: async (key: string, signal?: AbortSignal): Promise<TestResult> => (await request(`${path(key)}/test`, { method: 'POST', signal: signal ?? AbortSignal.timeout(1_800_000) })).json(),
    remove: async (key: string) => { await request(path(key), { method: 'DELETE' }) },
    removeMany: async (keys: string[]) => { await request('/connectors/delete', json('POST', { keys })) },
    access: async (key: string): Promise<AccessView> => (await request(`${path(key)}/access`)).json(),
    share: async (key: string, body: AccessChange): Promise<AccessView> => (await request(`${path(key)}/access`, json('PUT', body))).json(),
}
