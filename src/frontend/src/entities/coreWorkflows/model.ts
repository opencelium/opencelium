import type { WorkflowIssue } from '@features/workflow/problems/workflowProblems'

export type Kind = 'request' | 'operation' | 'if' | 'loop' | 'parallel'
export type Part = 'path' | 'query' | 'header' | 'body'
export type Step = {
    type: Kind
    name?: string
    connector?: string
    operation?: string
    method?: string
    protocol?: string
    url?: unknown
    condition?: unknown
    items?: unknown
    concurrency?: number
    contentType?: string
    request?: Partial<Record<Part, unknown>>
}
export type Entry = { alias: string; then?: Entry[]; else?: Entry[]; body?: Entry[]; branches?: Entry[][] }
export type Draft = { nodes: Record<string, Step>; order: Entry[]; layout?: Record<string, unknown> }
export type Body = { name: string; description: string | null; draft: Draft }
export type Summary = Pick<Body, 'name' | 'description'> & { key: string; owner: string }
export type Issue = { alias?: string; message: string; path: string; code: string }
export type Report = { errors: Issue[]; warnings: Issue[] }
export type Revision = { key: string; body: Body; etag: string; warnings: Issue[] }
function locate(draft: Draft, issue: Issue) {
    if (issue.alias && Object.hasOwn(draft.nodes, issue.alias)) return issue.alias
    let value: unknown = draft,
        alias: string | undefined
    const parts = issue.path.split('/').filter(Boolean)
    if (parts[0] === 'draft') parts.shift()
    if (['nodes', 'layout'].includes(parts[0]) && Object.hasOwn(draft.nodes, parts[1])) return parts[1]
    if (parts[0] !== 'order') return
    for (const k of parts) {
        if (!value || typeof value !== 'object' || !Object.hasOwn(value, k)) break
        value = (value as Record<string, unknown>)[k]
        if (value && typeof value === 'object' && 'alias' in value && typeof value.alias === 'string') alias = value.alias
    }
    return alias
}
export function group(draft: Draft, items: Issue[], severity: 'error' | 'warning') {
    const byNode = new Map<string, WorkflowIssue>()
    for (const issue of items) {
        const nodeId = locate(draft, issue) ?? ''
        const issueGroup: WorkflowIssue = byNode.get(nodeId) ?? { nodeId, title: nodeId || 'Workflow', problems: [] }
        issueGroup.problems.push({
            kind: 'validation',
            severity,
            message: [issue.message || issue.code, issue.path].filter(Boolean).join(' · '),
        })
        byNode.set(nodeId, issueGroup)
    }
    return [...byNode.values()]
}
export function patch(before: Body, after: Body) {
    const ops: { op: 'replace' | 'add' | 'remove'; path: string; value?: unknown }[] = []
    function object(x: unknown): x is Record<string, unknown> {
        return (
            !!x &&
            typeof x === 'object' &&
            !Array.isArray(x) &&
            !(JSON as JSON & { isRawJSON?: (v: unknown) => boolean }).isRawJSON?.(x)
        )
    }
    function visit(a: unknown, b: unknown, path: string) {
        if (a === b || JSON.stringify(a) === JSON.stringify(b)) return
        if (object(a) && object(b)) {
            for (const k of new Set([...Object.keys(a), ...Object.keys(b)])) {
                const p = path + '/' + k.replaceAll('~', '~0').replaceAll('/', '~1')
                if (!Object.hasOwn(b, k) || b[k] === undefined) {
                    if (Object.hasOwn(a, k) && a[k] !== undefined) ops.push({ op: 'remove', path: p })
                } else if (a[k] === undefined || !Object.hasOwn(a, k)) ops.push({ op: 'add', path: p, value: b[k] })
                else visit(a[k], b[k], p)
            }
        } else ops.push({ op: 'replace', path, value: b })
    }
    visit(before, after, '')
    return ops
}
