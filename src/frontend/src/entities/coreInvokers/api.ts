import { ApiFetchError } from '@shared/api/apiFetch'
import { clearCoreSession, refreshCore } from '@features/auth/core/session'
import type { AccessChange, AccessView, CheckResult, InvokerForm, InvokerItem, Revision, UploadItem, JsonObject } from './types'

export async function invokerRequest(path: string, options: RequestInit = {}): Promise<Response> {
    const tokens = await refreshCore()
    const send = (token: string) => {
        const headers = new Headers(options.headers)
        headers.set('Authorization', `Bearer ${token}`)
        return fetch(`/api${path}`, { ...options, headers, signal: options.signal ?? AbortSignal.timeout(30_000) })
    }
    let response = await send(tokens.sessionJwt)
    if (response.status === 401) {
        const next = await refreshCore(true, tokens.refreshToken)
        response = await send(next.sessionJwt)
        if (response.status === 401) clearCoreSession()
    }
    if (!response.ok && response.status !== 304) {
        const problem = await response.json().catch(() => null) as { code?: string } | null
        throw new ApiFetchError('Invoker request failed', { status: response.status, code: problem?.code, body: problem })
    }
    return response
}
const path = (key: string) => `/invokers/${encodeURIComponent(key)}`
const json = (method: string, body: unknown, etag?: string): RequestInit => ({ method, headers: { 'Content-Type': method === 'PATCH' ? 'application/merge-patch+json' : 'application/json', ...(etag ? { 'If-Match': etag } : {}) }, body: JSON.stringify(body) })
async function revision<T>(response: Response): Promise<Revision<T>> {
    const etag = response.headers.get('ETag')
    if (!etag) throw new ApiFetchError('Missing revision', { status: 428, code: 'revision-required' })
    return { value: await response.json() as T, etag }
}
function withRevision(etag: string) {
    if (!etag) throw new ApiFetchError('Missing revision', { status: 428, code: 'revision-required' })
    return etag
}
export const invokersApi = {
    list: async (all = false): Promise<InvokerItem[]> => (await invokerRequest(`/invokers${all ? '?all=true' : ''}`)).json(),
    read: async (key: string) => revision<InvokerForm>(await invokerRequest(path(key))),
    patch: async (key: string, body: JsonObject, etag: string) => revision<InvokerForm>(await invokerRequest(path(key), json('PATCH', body, withRevision(etag)))),
    replace: async (key: string, body: InvokerForm, etag: string) => revision<InvokerForm>(await invokerRequest(path(key), json('PUT', body, withRevision(etag)))),
    operation: async (key: string, id: string, body: JsonObject, etag: string) => revision<JsonObject>(await invokerRequest(`${path(key)}/operations/${encodeURIComponent(id)}`, json('PUT', body, withRevision(etag)))),
    upload: async (files: File[], replace: boolean): Promise<UploadItem[]> => {
        validateFiles(files)
        const body = new FormData()
        files.forEach(file => body.append('files', file))
        return (await invokerRequest(`/invokers${replace ? '?replace=true' : ''}`, { method: 'POST', body })).json()
    },
    check: async (file: File): Promise<CheckResult> => {
        validateFiles([file], true)
        return (await invokerRequest('/invokers/check', { method: 'POST', headers: { 'Content-Type': 'application/xml' }, body: file })).json()
    },
    remove: async (key: string) => { await invokerRequest(path(key), { method: 'DELETE' }) },
    removeMany: async (keys: string[]) => { await invokerRequest('/invokers/delete', json('POST', { keys })) },
    download: async (body: { keys: string[] } | { all: true }) => {
        const response = await invokerRequest('/invokers/download', json('POST', body))
        return { blob: await response.blob(), filename: downloadName(response.headers.get('Content-Disposition')) }
    },
    access: async (key: string): Promise<AccessView> => (await invokerRequest(`${path(key)}/access`)).json(),
    share: async (key: string, body: AccessChange): Promise<AccessView> => (await invokerRequest(`${path(key)}/access`, json('PUT', body))).json(),
    icon: (key: string, fingerprint?: string) => invokerRequest(`/icons/invokers/${encodeURIComponent(key)}`, fingerprint ? { headers: { 'If-None-Match': `"${fingerprint.replace(/^"|"$/g, '')}"` } } : {}),
    uploadIcon: async (key: string, file: File) => { await validateIcon(file); await invokerRequest(`/icons/invokers/${encodeURIComponent(key)}`, { method: 'PUT', headers: { 'Content-Type': file.type }, body: file }) },
    removeIcon: async (key: string) => { await invokerRequest(`/icons/invokers/${encodeURIComponent(key)}`, { method: 'DELETE' }) },
}
export function validateFiles(files: File[], xmlOnly = false) {
    const fail = (code: string): never => { throw new ApiFetchError('Invalid files', { status: 400, code }) }
    if (!files.length || files.length > 100 || (xmlOnly && files.length !== 1)) fail('invoker-file-count')
    if (!xmlOnly && files.reduce((sum, file) => sum + file.size, 0) > 20 * 1024 * 1024) fail('upload-too-large')
    if (files.some(file => !/\.xml$/i.test(file.name) && (xmlOnly || !/\.zip$/i.test(file.name)))) fail('unsupported-media-type')
    if (files.some(file => /\.zip$/i.test(file.name)) && files.length !== 1) fail('upload-file-mix')
}
export async function validateIcon(file: File) {
    if (!['image/png', 'image/jpeg'].includes(file.type)) throw new ApiFetchError('Invalid icon', { status: 415, code: 'unsupported-icon' })
    if (file.size > 5 * 1024 * 1024) throw new ApiFetchError('Icon too large', { status: 413, code: 'icon-too-large' })
    const bitmap = await createImageBitmap(file).catch(() => { throw new ApiFetchError('Invalid icon', { status: 415, code: 'unsupported-icon' }) })
    const tooLarge = bitmap.width > 4096 || bitmap.height > 4096
    bitmap.close()
    if (tooLarge) throw new ApiFetchError('Icon too large', { status: 413, code: 'icon-too-large' })
}
export function downloadName(header: string | null) {
    const extended = header?.match(/filename\*=UTF-8''([^;]+)/i)?.[1]
    let name = header?.match(/filename="((?:\\.|[^"\\])*)"/i)?.[1]?.replace(/\\(.)/g, '$1') ?? header?.match(/filename=([^;]+)/i)?.[1]?.trim()
    if (extended) { try { name = decodeURIComponent(extended) } catch { name ??= 'invokers.xml' } }
    return (name ?? 'invokers.xml').replace(/[\\/]/g, '_').split('').map(char => char.charCodeAt(0) < 32 ? '_' : char).join('')
}
export function saveDownload({ blob, filename }: { blob: Blob; filename: string }) {
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url; anchor.download = filename
    document.body.append(anchor); anchor.click(); anchor.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
}
