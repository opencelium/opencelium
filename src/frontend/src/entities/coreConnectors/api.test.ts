import { beforeEach, describe, expect, it, vi } from 'vitest'
vi.mock('@entities/coreInvokers/api', () => ({ invokerRequest: vi.fn() }))
vi.mock('@shared/api/apiFetch', () => ({ ApiFetchError: class extends Error { status: number; code?: string; body?: unknown; constructor(message: string, init: { status: number; code?: string; body?: unknown }) { super(message); this.status = init.status; this.code = init.code; this.body = init.body } } }))
import { invokerRequest as request } from '@entities/coreInvokers/api'
import { connectorsApi as api } from './api'
const response = (value: unknown = {}, etag = '"3"') => new Response(JSON.stringify(value), { headers: { ETag: etag } })
beforeEach(() => { vi.clearAllMocks(); vi.mocked(request).mockImplementation(async () => response()) })
describe('Core connectors API', () => {
    it.each([false, true])('lists all=%s', async all => {
        vi.mocked(request).mockResolvedValue(response([])); expect(await api.list(all)).toEqual([]); expect(request).toHaveBeenCalledWith(`/connectors${all ? '?all=true' : ''}`)
    })
    it('reads by key and keeps quoted ETag', async () => {
        vi.mocked(request).mockResolvedValue(response({ name: 'Example' })); expect(await api.read('a/b')).toEqual({ value: { name: 'Example' }, etag: '"3"' }); expect(request).toHaveBeenCalledWith('/connectors/a%2Fb')
    })
    it('creates with JSON and reads the initial revision', async () => {
        const body = { name: 'CRM', invoker: 'key', values: { token: 'value' } }; await api.create(body); expect(request).toHaveBeenCalledWith('/connectors', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
    })
    it.each(['patch', 'values'] as const)('uses merge patch and If-Match for %s', async method => {
        const body = method === 'patch' ? { description: null } : { values: { apiKey: null }, acceptAddresses: true }
        await api[method]('key', body, '"2"'); expect(request).toHaveBeenCalledWith(`/connectors/key${method === 'values' ? '/values' : ''}`, { method: 'PATCH', headers: { 'Content-Type': 'application/merge-patch+json', 'If-Match': '"2"' }, body: JSON.stringify(body) })
    })
    it.each(['', '*'])('refuses missing or wildcard revision %s', async etag => {
        await expect(api.patch('key', {}, etag)).rejects.toMatchObject({ code: 'revision-required' }); await expect(api.values('key', {}, etag)).rejects.toMatchObject({ code: 'revision-required' }); expect(request).not.toHaveBeenCalled()
    })
    it('rejects a missing response revision', async () => {
        vi.mocked(request).mockResolvedValue(new Response('{}')); await expect(api.read('key')).rejects.toMatchObject({ code: 'revision-required' })
    })
    it('tests with no body, no revision, and an extended abort signal', async () => {
        await api.test('key'); expect(request).toHaveBeenCalledWith('/connectors/key/test', { method: 'POST', signal: expect.any(AbortSignal) })
    })
    it('deletes one or a batch without If-Match or JSON response parsing', async () => {
        vi.mocked(request).mockResolvedValue(new Response(null, { status: 204 })); await api.remove('one'); await api.removeMany(['one', 'two']); expect(request).toHaveBeenNthCalledWith(1, '/connectors/one', { method: 'DELETE' }); expect(request).toHaveBeenNthCalledWith(2, '/connectors/delete', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{"keys":["one","two"]}' })
    })
    it('reads access and sends execute, everyone and removal changes', async () => {
        await api.access('key'); await api.share('key', { user: 'reader', level: 'execute' }); await api.share('key', { everyone: true, level: 'delete' }); await api.share('key', { user: 'reader', level: 'none' }); expect(request).toHaveBeenCalledWith('/connectors/key/access'); const bodies = vi.mocked(request).mock.calls.slice(1).map(([, options]) => JSON.parse(String(options?.body))); expect(bodies).toEqual([{ user: 'reader', level: 'execute' }, { everyone: true, level: 'delete' }, { user: 'reader', level: 'none' }])
    })
})
