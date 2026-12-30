import type { WorkflowConnectionState as State } from '@features/workflow/api/connectionMapper'
import type { WorkflowNodeModel as Node } from '@features/workflow/types/workflow.types'
import { buildQueryFromParams, buildQueryParamsFromEndpoint } from '@features/workflow/components/request-editor/url-editor/urlQueryParams.utils'
import { createEmptyMethodConfig, toAuthoredMethodConfig } from '@features/workflow/utils/requestConfig'
import { ALL_COLORS } from '@features/workflow/constants/colors'
import { createEmptyGroup, generateTreeByExpression } from '@features/workflow/components/condition-builder/conditionBuilder.utils'
import { toPayloadDescription } from '@features/workflow/utils/workflowPage.utils'
import type { Catalog } from './context'
import type { Body, Entry, Step, Draft } from './model'
// Copies inherit node data, but only the node loaded under this ID owns the alias.
const aliasOf = (n: Node) => n.data.coreAlias && n.id === 'core-' + n.data.coreAlias
    ? n.data.coreAlias : n.id.replace(/[^a-zA-Z0-9_]/g, '_')

// Optional references and JSONPath filters can contain a question mark.
function splitCoreUrl(url: string) {
    let depth = 0
    for (let i = 0; i < url.length; i++) {
        if (url[i] === '{') depth++
        else if (url[i] === '}' && depth) depth--
        else if (!depth && url[i] === '?') return { base: url.slice(0, i), query: url.slice(i) }
    }
    return { base: url, query: '' }
}

const object = (v: unknown): Record<string, unknown> =>
    v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {}
export function operationHeaders(value: unknown): Record<string, string> {
    if (!Array.isArray(value)) return object(value) as Record<string, string>
    return Object.fromEntries(value.map(item => {
        const header = object(item)
        return [String(header.name), String(header.value ?? '')]
    }))
}
function mapStrings(v: unknown, fn: (s: string) => string): unknown {
    if (typeof v === 'string') return fn(v)
    if (Array.isArray(v)) return v.map((x) => mapStrings(x, fn))
    if (v && typeof v === 'object' && !(JSON as JSON & { isRawJSON?: (v: unknown) => boolean }).isRawJSON?.(v))
        return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, mapStrings(x, fn)]))
    return v
}
export function fromCore(body: Body, connectors: Catalog): State {
    const { draft } = body
    for (const step of Object.values(draft.nodes)) {
        if (!['operation', 'request', 'if', 'loop', 'parallel'].includes(step.type))
            throw Error('Unsupported workflow node type: ' + step.type)
    }
    const nodes: State['nodes'] = [
            { id: 'start-1', type: 'start', position: { x: 120, y: 220 }, data: { kind: 'start', title: 'Start' } },
        ],
        edges: State['edges'] = []
    const colors = new Map(
        Object.keys(draft.nodes)
            .filter((a) => ['operation', 'request'].includes(draft.nodes[a].type))
            .map((a, i) => [a, ALL_COLORS[i]]),
    )
    const decode = (v: string) =>
        v
            .replace(/\{#global\.([\w-]+)(?:\.\$([^}]*))?\}/g, '{{global.$1$2}}')
            .replace(/\{#([\w-]+)\.(rs|rq)\.([^}]+)\}/g, (match, a, p, path) =>
                colors.get(a) ? '{%' + colors.get(a) + '.(' + (p === 'rs' ? 'response' : 'request') + ').' + path + '%}' : match,
            )
    const width = (entries: Entry[]): number => entries.reduce((total, entry) => {
        const branches = entry.branches ?? (entry.body ? [entry.body] : entry.then ? [entry.then, entry.else ?? []] : [])
        return total + Math.max(1, branches.reduce((sum, branch) => sum + Math.max(1, width(branch)), 0))
    }, 0)
    const coordinate = (value: unknown, fallback: number) => {
        if (value == null) return fallback
        const parsed = Number(JSON.stringify(value))
        return Number.isFinite(parsed) ? parsed : fallback
    }
    function visit(entries: Entry[], source: string, handle: string | undefined, x: number, y: number) {
        for (const entry of entries) {
            const a = entry.alias,
                step = draft.nodes[a],
                pos = object(draft.layout?.[a])
            const type =
                step.type === 'operation'
                    ? 'connector'
                    : step.type === 'loop'
                      ? 'loop'
                      : ['if', 'parallel'].includes(step.type)
                        ? 'if'
                        : 'system'
            const c = connectors.find((c) => c.key === step.connector)
            const id = 'core-' + a
            const node: Node = {
                id,
                type,
                position: { x: coordinate(pos.x, x), y: coordinate(pos.y, y) },
                data: {
                    kind: type,
                    coreAlias: a,
                    title: c?.title ?? step.name ?? a,
                    subtitle: step.name ?? step.operation ?? a,
                    labelEdited: !!step.name,
                    color: colors.get(a),
                    connector: c ? { connectorId: c.connectorId, title: c.title } : undefined,
                    coreBranches: entry.branches?.length,
                },
            }
            if (type === 'connector' || type === 'system') {
                const req = mapStrings(step.request ?? {}, decode) as Step['request']
                const url = decode(String(step.url ?? ''))
                const inline = splitCoreUrl(url).query
                const query = Object.entries(object(req?.query)).map(([key, value], i) => ({
                    key,
                    value: typeof value === 'string' ? value : JSON.stringify(value),
                    id: 'query-' + i,
                    enabled: true,
                }))
                node.data.methodConfig = {
                    ...createEmptyMethodConfig(),
                    name: step.operation,
                    url: query.length ? url + (inline ? '&' : '?') + buildQueryFromParams(query) : url,
                    method: step.method ?? 'GET',
                    headers: object(req?.header) as Record<string, string>,
                    queryParams: [...buildQueryParamsFromEndpoint(inline, undefined, false), ...query],
                    body: req?.body ?? {},
                    bodyFormat: step.contentType === 'application/xml' ? 'xml' : 'json',
                }
            } else if (step.type !== 'parallel') {
                const expression = decode(
                    type === 'loop' ? 'for ' + (step.items ?? '') : String(step.condition ?? '').replace(/ == /g, ' = '),
                )
                node.data.conditionConfig = {
                    expression,
                    operatorType: type,
                    tree: generateTreeByExpression(expression, type) ?? createEmptyGroup(type),
                }
            }
            nodes.push(node)
            edges.push({
                id: source + '>' + id,
                source,
                target: id,
                type: 'workflow-edge',
                sourceHandle: handle,
                targetHandle: handle && handle !== 'false' && handle !== 'right' ? 'top' : 'left',
            })
            const groups = entry.branches ?? (entry.body ? [entry.body] : entry.then ? [entry.then, entry.else ?? []] : [])
            let branchX = x
            groups.forEach((children, i) => {
                if (children.length)
                    visit(children, id, i ? 'branch-' + i : type === 'loop' ? 'bottom' : 'true', branchX, y + 210)
                branchX += Math.max(1, width(children)) * 260
            })
            source = id
            handle = type === 'if' ? 'false' : type === 'loop' ? 'right' : undefined
            x += Math.max(1, groups.reduce((sum, branch) => sum + Math.max(1, width(branch)), 0)) * 260
        }
    }
    visit(draft.order, 'start-1', undefined, 380, 220)
    const ui = object(object(draft.layout?.[draft.order[0]?.alias]).editor)
    if (Array.isArray(ui.comments)) for (const comment of ui.comments) if (comment?.type === 'comment') nodes.push(comment)
    return {
        nodes,
        edges,
        title: body.name,
        description: body.description ?? '',
        categoryId: null,
        versions: [],
        fieldBindings: Array.isArray(ui.bindings) ? ui.bindings : [],
    }
}
export function toCore(
    previous: Body,
    initial: State,
    connectors: Catalog,
    state: Pick<State, 'nodes' | 'edges' | 'title' | 'description' | 'fieldBindings'>,
): Body {
    const { nodes, edges } = state
    const layout = { ...previous.draft.layout }
    const draft: Draft = { nodes: Object.create(null), order: [], layout }
    const originals = new Map(initial.nodes.map(node => [node.id, node]))
    const visited = new Set<string>()
    const incoming = new Map(edges.map(edge => [edge.target, edge]))
    const byId = new Map(nodes.map(node => [node.id, node]))
    const byColor = new Map(nodes.map(node => [node.data.color?.toLowerCase(), node]))
    function loops(id: string) {
        const result = new Set<string>()
        const seen = new Set<string>()
        while (!seen.has(id)) {
            seen.add(id)
            const edge = incoming.get(id)
            if (!edge) break
            id = edge.source
            if (edge.sourceHandle === 'bottom' && byId.get(id)?.type === 'loop') result.add(id)
        }
        return result
    }
    function encodeReference(reader: Node, value: string) {
        return value
            .replace(/\{\{global\.([\w-]+)([^}]*)\}\}/g, (_, name, path) =>
                '{#global.' + name + (path ? '.$' + path : '') + '}')
            .replace(/\{%\s*(#[\da-f]{6})\.\((response|request)\)\.(.*?)\s*%\}|(#[\da-f]{6})\.\((response|request)\)\.([\w.$*[\]?-]+)/gi,
                (match, color, part, path, bareColor, barePart, barePath) => {
                    const target = byColor.get((color ?? bareColor).toLowerCase())
                    if (!target) return match
                    const scope = loops(reader.id)
                    const rounds = [...loops(target.id)].filter(id => !scope.has(id)).length
                    return '{#' + aliasOf(target) + '[*]'.repeat(rounds) +
                        ((part ?? barePart) === 'response' ? '.rs.' : '.rq.') + (path ?? barePath) + '}'
                })
    }
    function visit(source: string, handle?: string): Entry[] {
        const edge = edges.find((e) => e.source === source && (e.sourceHandle ?? undefined) === handle)
        if (!edge) return []
        const node = byId.get(edge.target)
        if (!node || visited.has(node.id)) throw Error('Invalid workflow edge')
        visited.add(node.id)
        const encode = (value: string) => encodeReference(node, value)
        const alias = aliasOf(node),
            data = node.data,
            old = previous.draft.nodes[alias],
            before = originals.get(node.id)?.data
        if (Object.hasOwn(draft.nodes, alias)) throw Error('Duplicate workflow alias')
        const type = data.coreBranches
            ? 'parallel'
            : node.type === 'connector'
              ? 'operation'
              : node.type === 'system'
                ? 'request'
                : node.type
        if (!type || type === 'comment' || type === 'notification' || type === 'trigger-connection' || type === 'start')
            throw Error('Unsupported workflow node')
        const step: Step = { ...old, type },
            entry: Entry = { alias }
        if (data.labelEdited) step.name = data.subtitle
        const origin = originals.get(node.id)?.position
        if (!origin || origin.x !== node.position.x || origin.y !== node.position.y)
            layout[alias] = { ...object(layout[alias]), ...node.position }
        if (type === 'parallel') {
            const count = Math.max(
                2,
                data.coreBranches ?? 2,
                ...edges
                    .filter((e) => e.source === node.id && e.sourceHandle?.startsWith('branch-'))
                    .map((e) => Number(e.sourceHandle!.slice(7)) + 1),
            )
            entry.branches = Array.from({ length: count }, (_, i) => visit(node.id, i ? 'branch-' + i : 'true'))
        } else if (type === 'if' || type === 'loop') {
            const expr = encode(data.conditionConfig?.expression ?? '')
            if (type === 'if') {
                entry.then = visit(node.id, 'true')
                entry.else = visit(node.id, 'branch-1')
                if (!old || before?.conditionConfig?.expression !== data.conditionConfig?.expression)
                    step.condition = expr.replace(/ = /g, ' == ')
            } else {
                entry.body = visit(node.id, 'bottom')
                if (!old || before?.conditionConfig?.expression !== data.conditionConfig?.expression)
                    step.items = expr.replace(/^for\s+/, '')
            }
        } else {
            const config = data.methodConfig ?? createEmptyMethodConfig()
            if (type === 'operation') {
                step.connector = connectors.find((c) => c.connectorId === data.connector?.connectorId)?.key ?? old?.connector
                step.operation = old ? (config.name ?? old.operation) : (config.name ?? data.subtitle)
            }
            const prior = before?.methodConfig
            if (!old || JSON.stringify(toAuthoredMethodConfig(prior)) !== JSON.stringify(toAuthoredMethodConfig(config))) {
                const resolve = (s: string) =>
                    s.replace(/#\{%([^%]+)%\}/g, (match, id) => config.endpointArgs[id.trim()]?.source ?? match)
                const url = resolve(config.url)
                const endpointChanged = !prior || prior.url !== config.url || url !== config.url ||
                    buildQueryFromParams(prior.queryParams) !== buildQueryFromParams(config.queryParams)
                if (endpointChanged)
                    step.url = encode(splitCoreUrl(url).base)
                step.method = config.method
                const request = { ...old?.request }
                if (!prior || JSON.stringify(prior.headers) !== JSON.stringify(config.headers))
                    request.header = mapStrings(config.headers, encode)
                if (!prior || JSON.stringify(prior.body) !== JSON.stringify(config.body))
                    request.body = mapStrings(config.body, encode)
                if (endpointChanged && (old?.request?.query !== undefined || config.queryParams.some(q => q.enabled && q.key)))
                    request.query = Object.fromEntries(
                        config.queryParams
                            .filter((q) => q.enabled && q.key)
                            .map((q) => {
                                const original = object(old?.request?.query)
                                const unchanged = prior?.queryParams.some(row => row.key === q.key && row.value === q.value)
                                return [encode(resolve(q.key)), unchanged && Object.hasOwn(original, q.key)
                                    ? original[q.key] : encode(resolve(q.value))]
                            }),
                    )
                if (prior?.bodyFormat !== config.bodyFormat)
                    step.contentType = config.bodyFormat === 'xml' ? 'application/xml' : 'application/' + config.bodyFormat
                if (Object.keys(request).length) step.request = request
            }
        }
        draft.nodes[alias] = step
        const next = node.type === 'if' ? 'false' : node.type === 'loop' ? 'right'
            : edges.find(edge => edge.source === node.id)?.sourceHandle ?? undefined
        return [entry, ...visit(node.id, next)]
    }
    draft.order = visit(nodes.find((n) => n.type === 'start')?.id ?? 'start-1')
    if (nodes.some((n) => n.type !== 'start' && n.type !== 'comment' && !visited.has(n.id))) throw Error('Disconnected workflow node')
    for (const a of Object.keys(previous.draft.nodes)) if (!Object.hasOwn(draft.nodes, a)) delete layout[a]
    const comments = nodes.filter((n) => n.type === 'comment').map(({ id, type, data, position }) => ({ id, type, data, position }))
    const first = draft.order[0]?.alias
    if (first && (comments.length || state.fieldBindings.length || object(layout[first]).editor))
        layout[first] = { ...object(layout[first]), editor: { comments, bindings: state.fieldBindings } }
    if (!previous.draft.layout && !Object.keys(layout).length) delete draft.layout
    const description = toPayloadDescription(state.description)
    return { name: state.title, description: description === initial.description ? previous.description : description || null, draft }
}
export { aliasOf }
