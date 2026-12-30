import { describe, it, expect } from 'vitest'
import { group, patch, type Body, type Draft } from './model'
import { fromCore, toCore, operationHeaders } from './adapter'
const draft: Draft = {
    nodes: {
        a: { type: 'request', url: 'https://example.org/x', request: { header: { Authorization: '{#global.token}' } } },
        p: { type: 'parallel' },
        b: { type: 'operation' },
        c: { type: 'request' },
        loop: { type: 'loop' },
        d: { type: 'request' },
        end: { type: 'if' },
    },
    order: [
        { alias: 'a' },
        { alias: 'p', branches: [[{ alias: 'b' }], [{ alias: 'c' }]] },
        { alias: 'loop', body: [{ alias: 'd' }] },
        { alias: 'end', then: [], else: [] },
    ],
}
describe('Core workflow draft', () => {
    it.each(['if', 'loop', 'operation', 'parallel', 'request'] as const)('projects %s onto the canvas', (type) => {
        const step = { type }
        const entry = {
            alias: 'first',
            ...(type === 'parallel'
                ? { branches: [[], []] }
                : type === 'if'
                  ? { then: [], else: [] }
                  : type === 'loop'
                    ? { body: [] }
                    : {}),
        }
        const body = { name: 'Example', description: null, draft: { nodes: { first: step }, order: [entry] } }
        const state = fromCore(body, [])
        expect(state.nodes[1].data.coreAlias).toBe('first')
        expect(toCore(body, state, [], state).draft.order).toEqual(body.draft.order)
    })
    it('round trips nested branches and references', () => {
        const body = { name: 'Nested', description: null, draft }
        const state = fromCore(body, [])
        const saved = toCore(body, state, [], state)
        expect(saved.draft.order).toEqual(draft.order)
        expect(saved.draft.nodes.a).toEqual(draft.nodes.a)
    })
    it('uses alias and nested order pointers for all issues', () => {
        const issues = group(
            draft,
            [
                { code: 'e', message: 'one', alias: 'c', path: '/draft/nodes/c/url' },
                { code: 'w', message: 'two', path: '/draft/order/1/branches/1/0/alias' },
            ],
            'warning',
        )
        expect(issues).toHaveLength(1)
        expect(issues[0].nodeId).toBe('c')
        expect(issues[0].problems).toHaveLength(2)
    })
    it('escapes pointers in PATCH', () => {
        const source: Body = { name: 'a', description: null, draft }
        const next = {
            ...source,
            draft: { ...draft, nodes: { ...draft.nodes, a: { ...draft.nodes.a, request: { header: { 'x/y~z': 'value' } } } } },
        }
        expect(patch(source, next)).toEqual([
            { op: 'remove', path: '/draft/nodes/a/request/header/Authorization' },
            { op: 'add', path: '/draft/nodes/a/request/header/x~1y~0z', value: 'value' },
        ])
    })
})

it('only patches the name when the server omitted layout', () => {
    const body = {
        name: 'Before',
        description: null,
        draft: { nodes: { one: { type: 'request' as const, url: 'https://example.org', method: 'GET' } }, order: [{ alias: 'one' }] },
    }
    const state = fromCore(body, [])
    expect(patch(body, toCore(body, state, [], { ...state, title: 'After' }))).toEqual([
        { op: 'replace', path: '/name', value: 'After' },
    ])
})
it('encodes references inserted by the shared request editor', () => {
    const body: Body = {
        name: 'Test',
        description: null,
        draft: {
            nodes: { one: { type: 'request', url: 'https://example.org' }, two: { type: 'request', url: 'https://example.org' } },
            order: [{ alias: 'one' }, { alias: 'two' }],
        },
    }
    const state = fromCore(body, [])
    const edited = structuredClone(state)
    const cfg = edited.nodes[2].data.methodConfig!
    cfg.body = { source: state.nodes[1].data.color + '.(response).body.$.id', global: '{{global.item}}' }
    cfg.queryParams = [{ id: 'query', enabled: true, key: 'key', value: '#{%token%}' }]
    cfg.endpointArgs = { token: { id: 'token', source: state.nodes[1].data.color + '.(response).body.$.name' } }
    expect(toCore(body, state, [], edited).draft.nodes.two.request).toMatchObject({
        body: { source: '{#one.rs.body.$.id}', global: '{#global.item}' },
        query: { key: '{#one.rs.body.$.name}' },
    })
})

it('does not project unsupported node types as editable requests', () => {
    const body = { name: 'Unsupported', description: null, draft: { nodes: { script: { type: 'script' } }, order: [{ alias: 'script' }] } } as unknown as Body
    expect(() => fromCore(body, [])).toThrow('Unsupported workflow node type: script')
})

it('adapts invoker header entries to the workflow header object', () => {
    expect(operationHeaders([{ name: 'Authorization', value: '{token}' }])).toEqual({ Authorization: '{token}' })
    expect(operationHeaders({ Authorization: '{token}' })).toEqual({ Authorization: '{token}' })
    expect(operationHeaders(undefined)).toEqual({})
})

it('places parallel branches side by side rather than as a sequence', () => {
    const body: Body = { name: 'Branches', description: null, draft: { nodes: { p: { type: 'parallel' }, a: { type: 'request' }, b: { type: 'request' }, next: { type: 'request' } }, order: [{ alias: 'p', branches: [[{ alias: 'a' }], [{ alias: 'b' }]] }, { alias: 'next' }] } }
    const graph = fromCore(body, [])
    const a = graph.nodes.find(n => n.id === 'core-a')!, b = graph.nodes.find(n => n.id === 'core-b')!, p = graph.nodes.find(n => n.id === 'core-p')!, next = graph.nodes.find(n => n.id === 'core-next')!
    expect(a.position.y).toBe(b.position.y)
    expect(b.position.x - a.position.x).toBeGreaterThanOrEqual(260)
    expect(a.position.y).toBeGreaterThan(p.position.y)
    expect(next.position.y).toBe(p.position.y)
    expect(next.position.x).toBeGreaterThan(b.position.x)
    expect(graph.edges.filter(e => e.source === p.id).map(e => [e.sourceHandle, e.target])).toEqual([['true', a.id], ['branch-1', b.id], ['false', next.id]])
    expect(toCore(body, graph, [], graph).draft.order).toEqual(body.draft.order)
})
it('reserves the full nested branch width before placing ELSE and continuation', () => {
    const body: Body = { name: 'Nested', description: null, draft: { nodes: { gate: { type: 'if' }, p: { type: 'parallel' }, a: { type: 'request' }, b: { type: 'request' }, other: { type: 'request' }, next: { type: 'request' } }, order: [{ alias: 'gate', then: [{ alias: 'p', branches: [[{ alias: 'a' }], [{ alias: 'b' }]] }], else: [{ alias: 'other' }] }, { alias: 'next' }] } }
    const graph = fromCore(body, [])
    const at = (id: string) => graph.nodes.find(n => n.id === 'core-' + id)!.position
    expect(at('other').y).toBe(at('p').y)
    expect(at('other').x).toBeGreaterThan(at('b').x)
    expect(at('next').x).toBeGreaterThan(at('other').x)
    expect(toCore(body, graph, [], graph).draft.order).toEqual(body.draft.order)
})
it('preserves saved positions, including raw JSON coordinates from Core', async () => {
    const { parse } = await import('../coreVariables/api')
    const body = parse('{"name":"Layout","description":null,"draft":{"nodes":{"a":{"type":"request"}},"order":[{"alias":"a"}],"layout":{"a":{"x":173,"y":431}}}}') as Body
    expect(fromCore(body, []).nodes[1].position).toEqual({ x: 173, y: 431 })
})

it('adds a round selector only for references outside the loop', () => {
    const body: Body = { name: 'Rounds', description: null, draft: {
        nodes: { loop: { type: 'loop', items: '{#global.users}' }, a: { type: 'request' },
            b: { type: 'request' }, c: { type: 'request' } },
        order: [{ alias: 'loop', body: [{ alias: 'a' }, { alias: 'b' }] }, { alias: 'c' }],
    } }
    const state = fromCore(body, [])
    const edited = structuredClone(state)
    const source = edited.nodes[2].data.color + '.(response).body.$.id'
    for (const node of edited.nodes.slice(3)) node.data.methodConfig!.body = { source }
    const { nodes } = toCore(body, state, [], edited).draft
    expect(nodes.b.request?.body).toEqual({ source: '{#a.rs.body.$.id}' })
    expect(nodes.c.request?.body).toEqual({ source: '{#a[*].rs.body.$.id}' })
})

it('keeps query values and global paths when the request editor rebuilds the URL', () => {
    const body: Body = { name: 'Query', description: null, draft: {
        nodes: { a: { type: 'request', method: 'GET', url: 'https://example.org?limit=10',
            request: { query: { team: '{#global.defaults.$.team}', page: 2 } } } },
        order: [{ alias: 'a' }],
    } }
    const state = fromCore(body, [])
    const edited = structuredClone(state)
    const config = edited.nodes[1].data.methodConfig!
    expect(config.url).toBe('https://example.org?limit=10&team={{global.defaults.team}}&page=2')
    config.queryParams[1].value = '{{global.defaults.teams[0]}}'
    const saved = toCore(body, state, [], edited).draft.nodes.a
    expect(saved.url).toBe('https://example.org')
    expect(saved.request?.query).toEqual({ limit: '10', team: '{#global.defaults.$.teams[0]}', page: 2 })
})

it('shows the HTTP method and path in reference pickers without changing the alias or payload', async () => {
    const { withCoreMethodLabel } = await import('./methodLabel')
    const body: Body = { name: 'Test', description: null, draft: {
        nodes: { system_abc: { type: 'request', method: 'GET', url: 'https://example.org/posts?page=1' } },
        order: [{ alias: 'system_abc' }],
    } }
    const state = fromCore(body, [])
    const nodes = state.nodes.map(withCoreMethodLabel)
    expect(nodes[1].data.subtitle).toBe('GET /posts')
    expect(toCore(body, state, [], { ...state, nodes })).toEqual(body)
    nodes[1].data.labelEdited = true
    nodes[1].data.subtitle = 'Read posts'
    expect(withCoreMethodLabel(nodes[1]).data.subtitle).toBe('Read posts')
})

it('assigns a separate alias to a copy of a persisted node', () => {
    const body: Body = { name: 'Copy', description: null, draft: {
        nodes: { original: { type: 'request', method: 'GET', url: 'https://example.org' } },
        order: [{ alias: 'original' }],
    } }
    const state = fromCore(body, [])
    const copy = { ...state.nodes[1], id: 'system-1234' }
    const saved = toCore(body, state, [], { ...state, nodes: [...state.nodes, copy],
        edges: [...state.edges, { id: 'copy', source: state.nodes[1].id, target: copy.id }] })
    expect(saved.draft.order).toEqual([{ alias: 'original' }, { alias: 'system_1234' }])
})

it('keeps optional references in the URL and leaves an empty description unchanged', () => {
    const url = 'https://example.org/{#webhook.body.$.id?}'
    const body: Body = { name: 'URL', description: '', draft: {
        nodes: { a: { type: 'request', method: 'GET', url } }, order: [{ alias: 'a' }],
    } }
    const state = fromCore(body, [])
    const edited = structuredClone(state)
    const config = edited.nodes[1].data.methodConfig!
    expect(config.queryParams).toHaveLength(0)
    config.url += '/posts'
    expect(patch(body, toCore(body, state, [], edited))).toEqual([
        { op: 'replace', path: '/draft/nodes/a/url', value: url + '/posts' },
    ])
})
