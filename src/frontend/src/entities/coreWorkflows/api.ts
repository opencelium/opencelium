import { invokerRequest as request } from '../coreInvokers/api'
import { parse } from '../coreVariables/api'
import { patch, type Summary, type Body, type Revision, type Report } from './model'
const base = '/workflows'
const path = (id: string) => base + '/' + encodeURIComponent(id)
const json = (method: string, body: unknown, etag?: string) => ({
    method,
    body: JSON.stringify(body),
    headers: {
        'Content-Type': method === 'PATCH' ? 'application/json-patch+json' : 'application/json',
        ...(etag ? { 'If-Match': etag } : {}),
    },
})
async function revision(response: Response): Promise<Revision> {
    const etag = response.headers.get('ETag')
    if (!etag || etag === '*') throw new Error('Missing ETag')
    const { key, name, description = null, draft, warnings = [] } = parse(await response.text())
    return { key, etag, body: { name, description, draft }, warnings }
}
export const api = {
    list: async (): Promise<Summary[]> => (await request(base)).json(),
    read: async (id: string) => revision(await request(path(id))),
    remove: (id: string) => request(path(id), { method: 'DELETE' }),
    check: async (body: Body, key?: string): Promise<Report> =>
        (await request(base + '/check', json('POST', { ...body, key }))).json(),
    async save(body: Body, old?: Revision, partial = false): Promise<Revision> {
        if (!old) return revision(await request(base, json('POST', body)))
        const delta = partial ? patch(old.body, body) : []
        if (partial && !delta.length) return old
        return revision(
            await request(
                path(old.key),
                partial && delta.length <= 1000 ? json('PATCH', delta, old.etag) : json('PUT', body, old.etag),
            ),
        )
    },
}
