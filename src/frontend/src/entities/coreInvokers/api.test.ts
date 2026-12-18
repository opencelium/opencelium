import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
vi.mock('@features/auth/core/session', () => ({ refreshCore: vi.fn(), clearCoreSession: vi.fn() }))
vi.mock('@shared/api/apiFetch', () => ({ ApiFetchError: class extends Error { status: number; code?: string; body?: unknown; constructor(message: string, init: { status: number; code?: string; body?: unknown }) { super(message); this.status = init.status; this.code = init.code; this.body = init.body } } }))
import { refreshCore, clearCoreSession } from '@features/auth/core/session'
import { ApiFetchError } from '@shared/api/apiFetch'
import { invokersApi as api, validateFiles, validateIcon, downloadName } from './api'
import { metadataErrors, problem } from './helpers'
import { clearInvokerIcons, loadInvokerIcon } from './iconCache'
const fetcher = vi.fn<typeof fetch>()
const reply = (value: unknown, status = 200, headers = {}) => new Response(status === 204 ? null : JSON.stringify(value), { status, headers })
const last = () => fetcher.mock.calls.at(-1)!
const body = () => JSON.parse(last()[1]!.body as string)
beforeEach(() => { vi.stubGlobal('fetch', fetcher); fetcher.mockReset().mockImplementation(async () => reply({})); vi.mocked(refreshCore).mockReset().mockResolvedValue({ sessionJwt: 'jwt', refreshToken: 'refresh', sessionJwtExpiresAt: '', refreshTokenExpiresAt: '' }); vi.mocked(clearCoreSession).mockClear(); clearInvokerIcons() })
afterEach(() => vi.unstubAllGlobals())
describe('Core invoker API', () => {
    it.each([false, true])('lists invokers with all=%s and JWT', async all => {
        fetcher.mockResolvedValueOnce(reply([{ key: 'key', access: 'view' }]))
        expect(await api.list(all)).toEqual([{ key: 'key', access: 'view' }]); expect(last()[0]).toBe(`/api/invokers${all ? '?all=true' : ''}`)
        expect(new Headers(last()[1]?.headers).get('Authorization')).toBe('Bearer jwt')
    })
    it('reads JSON and the quoted revision using the encoded key', async () => {
        fetcher.mockResolvedValueOnce(reply({ name: 'Example' }, 200, { ETag: '"3"' })); expect(await api.read('a/b')).toEqual({ value: { name: 'Example' }, etag: '"3"' }); expect(last()[0]).toBe('/api/invokers/a%2Fb')
    })
    it.each(['patch', 'replace', 'operation'] as const)('sends %s with If-Match and reads the new revision', async action => {
        fetcher.mockResolvedValueOnce(reply({ name: 'Changed', id: 'op' }, 200, { ETag: '"4"' }))
        const result = action === 'patch' ? await api.patch('key', { name: 'Changed' }, '"3"') : action === 'replace' ? await api.replace('key', { name: 'Changed' }, '"3"') : await api.operation('key', 'op', { id: 'op' }, '"3"')
        expect(result.etag).toBe('"4"'); expect(new Headers(last()[1]?.headers).get('If-Match')).toBe('"3"'); expect(new Headers(last()[1]?.headers).get('Content-Type')).toBe(action === 'patch' ? 'application/merge-patch+json' : 'application/json'); expect(last()[1]?.method).toBe(action === 'patch' ? 'PATCH' : 'PUT')
        expect(last()[0]).toBe(action === 'operation' ? '/api/invokers/key/operations/op' : '/api/invokers/key')
    })
    it('requires revisions before changes and after reads', async () => {
        await expect(api.patch('key', {}, '')).rejects.toMatchObject({ code: 'revision-required' }); expect(fetcher).not.toHaveBeenCalled(); await expect(api.read('key')).rejects.toMatchObject({ code: 'revision-required' })
    })
    it('preserves revision conflicts and validation errors', async () => {
        fetcher.mockResolvedValueOnce(reply({ code: 'revision-mismatch' }, 412)); await expect(api.patch('key', {}, '"1"')).rejects.toMatchObject({ status: 412, code: 'revision-mismatch' })
        const error = new ApiFetchError('', { status: 400, code: 'invalid-invoker', body: { errors: [{ path: '$.name', message: 'Name required' }, { path: '$.tags[0]', message: 'Invalid tag' }, { path: '$.operations[0].id', message: 'Invalid operation' }] } })
        expect(metadataErrors(error)).toEqual({ fields: { name: 'Name required', tags: 'Invalid tag' }, other: [{ path: '$.operations[0].id', message: 'Invalid operation' }] })
    })
    it('uploads multipart XML and retains created/replaced/invalid results and warnings', async () => {
        const results = [{ file: 'a.xml', result: 'created', name: 'Example_2', warnings: [{ code: 'name-in-use', message: 'Renamed' }] }, { file: 'b.xml', result: 'replaced', converted: true }, { file: 'c.xml', result: 'invalid', errors: [{ line: 2, path: '/invoker/name', message: 'Invalid' }] }]
        fetcher.mockResolvedValueOnce(reply(results)); expect(await api.upload([new File([], 'a.xml'), new File([], 'b.xml')], true)).toEqual(results)
        expect(last()[0]).toBe('/api/invokers?replace=true'); expect((last()[1]?.body as FormData).getAll('files')).toHaveLength(2); expect(new Headers(last()[1]?.headers).has('Content-Type')).toBe(false)
    })
    it('uploads one ZIP and checks XML without saving', async () => {
        await api.upload([new File([], 'a.zip')], false); expect(last()[0]).toBe('/api/invokers')
        const result = { valid: false, errors: [{ line: 3, path: '/invoker', code: 'invalid', message: 'Invalid' }], converted: true }
        fetcher.mockResolvedValueOnce(reply(result)); expect(await api.check(new File(['<invoker/>'], 'a.xml'))).toEqual(result); expect(last()[0]).toBe('/api/invokers/check'); expect(new Headers(last()[1]?.headers).get('Content-Type')).toBe('application/xml')
    })
    it.each([[], Array.from({ length: 101 }, () => new File([], 'a.xml')), [new File([], 'a.txt')], [new File([], 'a.xml'), new File([], 'a.zip')]].map(files => ({ files })))('rejects invalid file selections', ({ files }) => { expect(() => validateFiles(files)).toThrow(); expect(fetcher).not.toHaveBeenCalled() })
    it('checks total upload size and restricts checks to XML', () => {
        const file = new File([], 'a.xml'); Object.defineProperty(file, 'size', { value: 20 * 1024 * 1024 + 1 }); expect(() => validateFiles([file])).toThrow(); expect(() => validateFiles([new File([], 'a.zip')], true)).toThrow()
    })
    it('uses the server-configured size limit for XML check instead of the upload limit', async () => {
        const file = new File([], 'large.xml'); Object.defineProperty(file, 'size', { value: 21 * 1024 * 1024 })
        expect(() => validateFiles([file], true)).not.toThrow()
        expect(() => validateFiles([file], false)).toThrow()
        fetcher.mockResolvedValueOnce(reply({ code: 'invoker-too-large' }, 413))
        await expect(api.check(file)).rejects.toMatchObject({ code: 'invoker-too-large' })
        expect(last()[0]).toBe('/api/invokers/check')
    })
    it('deletes single and bulk invokers in one request each', async () => {
        fetcher.mockImplementation(async () => reply(null, 204)); await api.remove('key'); expect(last()[1]?.method).toBe('DELETE'); await api.removeMany(['a', 'b']); expect(last()[0]).toBe('/api/invokers/delete'); expect(body()).toEqual({ keys: ['a', 'b'] })
    })
    it.each(['access-denied', 'invoker-not-found'])('retains bulk error keys for %s without clearing session', async code => {
        fetcher.mockResolvedValueOnce(reply({ code, keys: ['missing'] }, code === 'access-denied' ? 403 : 404))
        try { await api.removeMany(['a', 'missing']); expect.fail() } catch (error) { expect(problem(error).keys).toEqual(['missing']) }
        expect(fetcher).toHaveBeenCalledTimes(1); expect(clearCoreSession).not.toHaveBeenCalled()
    })
    it.each([{ keys: ['a'] }, { keys: ['a', 'b'] }, { all: true as const }])('downloads XML/ZIP/all with Content-Disposition filename', async request => {
        fetcher.mockResolvedValueOnce(new Response('file bytes', { headers: { 'Content-Disposition': 'attachment; filename="export.zip"' } })); const result = await api.download(request); expect(result.filename).toBe('export.zip'); expect(await result.blob.text()).toBe('file bytes'); expect(body()).toEqual(request)
    })
    it('reads UTF-8 download names and strips path separators', () => {
        expect(downloadName("attachment; filename=fallback.xml; filename*=UTF-8''Beispiel%20%C3%A4.xml")).toBe('Beispiel ä.xml'); expect(downloadName('attachment; filename="../a.xml"')).toBe('.._a.xml')
    })
    it('reads ACL and changes/removes user and everyone entries', async () => {
        const acl = { owner: 'owner', entries: [{ everyone: true, user: null, level: 'view' }] }; fetcher.mockImplementation(async () => reply(acl)); expect(await api.access('key')).toEqual(acl)
        await api.share('key', { user: 'reader', level: 'edit' }); expect(body()).toEqual({ user: 'reader', level: 'edit' }); await api.share('key', { everyone: true, level: 'none' }); expect(body()).toEqual({ everyone: true, level: 'none' })
    })
    it.each(['unknown-user', 'ambiguous-user', 'owner-access-entry', 'invalid-access-request'])('preserves ACL error %s', async code => {
        fetcher.mockResolvedValueOnce(reply({ code }, 400)); await expect(api.share('key', { user: 'x', level: 'view' })).rejects.toMatchObject({ code })
    })
    it('caches authenticated icons by user, key and fingerprint', async () => {
        fetcher.mockImplementation(async () => new Response('png')); await Promise.all([loadInvokerIcon('u1', 'key', 'fp1'), loadInvokerIcon('u1', 'key', 'fp1')]); expect(fetcher).toHaveBeenCalledTimes(1)
        expect(last()[0]).toBe('/api/icons/invokers/key'); expect(new Headers(last()[1]?.headers).get('Authorization')).toBe('Bearer jwt'); await loadInvokerIcon('u1', 'key', 'fp2'); await loadInvokerIcon('u2', 'key', 'fp2'); expect(fetcher).toHaveBeenCalledTimes(3)
    })
    it('accepts a conditional icon response without parsing a 304 body', async () => {
        fetcher.mockResolvedValueOnce(new Response(null, { status: 304 })); expect((await api.icon('key', 'fp')).status).toBe(304); expect(new Headers(last()[1]?.headers).get('If-None-Match')).toBe('"fp"')
    })
    it('retries failed icons and preserves icons-busy', async () => {
        fetcher.mockResolvedValueOnce(reply({ code: 'icons-busy' }, 503)).mockResolvedValueOnce(new Response('png')); await expect(loadInvokerIcon('u', 'key', 'fp')).rejects.toMatchObject({ code: 'icons-busy' }); await loadInvokerIcon('u', 'key', 'fp'); expect(fetcher).toHaveBeenCalledTimes(2)
    })
    it('uploads PNG/JPEG and removes icons', async () => {
        const close = vi.fn(); vi.stubGlobal('createImageBitmap', vi.fn().mockResolvedValue({ width: 128, height: 128, close })); fetcher.mockImplementation(async () => reply(null, 204))
        await api.uploadIcon('key', new File(['png'], 'a.png', { type: 'image/png' })); expect(last()[1]?.method).toBe('PUT'); expect(close).toHaveBeenCalled(); await api.removeIcon('key'); expect(last()[1]?.method).toBe('DELETE')
    })
    it('validates icon type, size and dimensions before requests', async () => {
        await expect(validateIcon(new File([], 'a.svg', { type: 'image/svg+xml' }))).rejects.toMatchObject({ code: 'unsupported-icon' }); const large = new File([], 'a.jpg', { type: 'image/jpeg' }); Object.defineProperty(large, 'size', { value: 5 * 1024 * 1024 + 1 }); await expect(validateIcon(large)).rejects.toMatchObject({ code: 'icon-too-large' })
        vi.stubGlobal('createImageBitmap', vi.fn().mockResolvedValue({ width: 4097, height: 1, close: vi.fn() })); await expect(validateIcon(new File([], 'a.png', { type: 'image/png' }))).rejects.toMatchObject({ code: 'icon-too-large' }); expect(fetcher).not.toHaveBeenCalled()
    })
    it.each(['no-invokers', 'invoker-not-found', 'download-failed'])('preserves download failure %s and missing keys', async code => {
        fetcher.mockResolvedValueOnce(reply({ code, keys: ['absent'] }, 404)); await expect(api.download({ keys: ['absent'] })).rejects.toMatchObject({ code, body: { code, keys: ['absent'] } })
    })
    it('clears the session only after the refreshed JWT is also refused', async () => {
        fetcher.mockImplementation(async () => reply({}, 401)); await expect(api.list()).rejects.toMatchObject({ status: 401 }); expect(clearCoreSession).toHaveBeenCalledTimes(1)
    })
    it('keeps the session on a server failure', async () => {
        fetcher.mockResolvedValueOnce(reply({ code: 'change-failed' }, 500)); await expect(api.patch('key', {}, '"1"')).rejects.toMatchObject({ code: 'change-failed' }); expect(clearCoreSession).not.toHaveBeenCalled(); expect(fetcher).toHaveBeenCalledTimes(1)
    })
    it('retries a 401 with a fresh JWT and the same multipart body', async () => {
        vi.mocked(refreshCore).mockResolvedValueOnce({ sessionJwt: 'old', refreshToken: 'refresh', sessionJwtExpiresAt: '', refreshTokenExpiresAt: '' }).mockResolvedValueOnce({ sessionJwt: 'new', refreshToken: 'next', sessionJwtExpiresAt: '', refreshTokenExpiresAt: '' }); fetcher.mockResolvedValueOnce(reply({}, 401)).mockResolvedValueOnce(reply([])); await api.upload([new File([], 'a.xml')], false); expect(new Headers(last()[1]?.headers).get('Authorization')).toBe('Bearer new'); expect(fetcher.mock.calls[0][1]?.body).toBe(last()[1]?.body)
    })
})
