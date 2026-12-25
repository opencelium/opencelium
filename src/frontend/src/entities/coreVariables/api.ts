import { invokerRequest as request } from '@entities/coreInvokers/api'
import type { AccessLevel, AccessView, AccessChange } from '@entities/coreConnectors/types'
import { ApiFetchError } from '@shared/api/apiFetch'

export type Workflow = { key: string; name: string }
export type Fields = {
    name: string
    description: string | null
    workflows: string[] | null
    secret: boolean
    addresses: string[] | null
    value: unknown
}
export type Variable = Fields & { key: string; access: AccessLevel; owner: string | null }
export type Revision = { item: Variable; etag: string }

const base = '/global-variables'
const path = (key: string) => base + '/' + encodeURIComponent(key)

export function parse(text: string) {
    const json = JSON as JSON & { rawJSON?: (source: string) => unknown }
    return JSON.parse(text, (_key, value, context?: { source?: string }) =>
        typeof value === 'number' && context?.source && json.rawJSON ? json.rawJSON(context.source) : value,
    )
}
const json = (method: string, body: unknown, etag?: string) => ({
    method,
    headers: { 'Content-Type': 'application/json', ...(etag ? { 'If-Match': etag } : {}) },
    body: JSON.stringify(body),
})
export const variablesApi = {
    list: async (): Promise<Variable[]> => parse(await (await request(base)).text()),
    workflows: async (): Promise<Workflow[]> => (await request('/workflows')).json(),
    async read(key: string): Promise<Revision> {
        const response = await request(path(key))
        const etag = response.headers.get('ETag')
        if (!etag || etag === '*') throw new ApiFetchError('Missing revision', { status: 428, code: 'revision-required' })
        return { item: parse(await response.text()), etag }
    },
    async save(body: Partial<Fields>, original?: Revision) {
        if (original) await request(path(original.item.key), json('PATCH', body, original.etag))
        else await request(base, json('POST', body))
    },
    async remove(key: string) {
        await request(path(key), { method: 'DELETE' })
    },
    access: async (key: string): Promise<AccessView> => (await request(path(key) + '/access')).json(),
    share: async (key: string, body: AccessChange): Promise<AccessView> =>
        (await request(path(key) + '/access', json('PUT', body))).json(),
}
