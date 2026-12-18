import { ApiFetchError } from '@shared/api/apiFetch'
import type { InvokerForm, Issue, JsonObject } from './types'
export function problem(error: unknown): { code: string; keys: string[]; errors: Issue[] } {
    if (!(error instanceof ApiFetchError)) return { code: 'request-failed', keys: [], errors: [] }
    const body = error.body as { keys?: string[]; errors?: Issue[] } | undefined
    return { code: error.code ?? 'request-failed', keys: Array.isArray(body?.keys) ? body.keys : [], errors: Array.isArray(body?.errors) ? body.errors : [] }
}
export function metadataErrors(error: unknown) {
    const data = problem(error)
    const fields: Record<string, string> = {}
    const other: Issue[] = []
    for (const issue of data.errors) {
        const match = issue.path?.match(/^\$\.(name|description|hint|license|tags)(?:\[\d+\])?$/)
        if (match) fields[match[1]] = [fields[match[1]], issue.message].filter(Boolean).join('; ')
        else other.push(issue)
    }
    return { fields, other }
}

export const metadataFields = ['name', 'description', 'hint', 'license', 'tags'] as const
export function metadataPatch(original: InvokerForm, draft: Record<string, string>): JsonObject {
    const patch: JsonObject = {}
    for (const field of metadataFields) {
        const previous = field === 'tags' ? (original.tags ?? []).join('\n') : String(original[field] ?? '')
        if (draft[field] === previous) continue
        patch[field] = field === 'tags' ? draft[field].split(/\r?\n/).map(tag => tag.trim()).filter(Boolean) : draft[field] || (field === 'name' ? '' : null)
    }
    return patch
}
