import { expect, it } from 'vitest'
import { fromCore, toCore } from './adapter'
import { labelCoreEdges, separateCoreBranches } from './graphLayout'
import type { Body } from './model'
const body: Body = { name: 'Parallel', description: null, draft: { nodes: { p: { type: 'parallel' }, a: { type: 'request' }, b: { type: 'request' }, next: { type: 'request' } }, order: [{ alias: 'p', branches: [[{ alias: 'a' }], [{ alias: 'b' }]] }, { alias: 'next' }] } }
it('labels branches without turning them into sequential connections', () => {
    const graph = fromCore(body, [])
    const edges = labelCoreEdges(graph.nodes, graph.edges)
    expect(edges.filter(e => e.source === 'core-p').map(e => e.data?.coreBranchLabel)).toEqual(['1', '2', undefined])
    expect(toCore(body, graph, [], { ...graph, edges }).draft.order).toEqual(body.draft.order)
})
it('moves overlapping branch subtrees and keeps the continuation clear', () => {
    const graph = fromCore(body, [])
    const overlapped = graph.nodes.map(node => node.type === 'start' ? node : { ...node, position: { x: 380, y: node.position.y } })
    const arranged = separateCoreBranches(overlapped, graph.edges)
    const x = (id: string) => arranged.find(node => node.id === 'core-' + id)!.position.x
    expect(x('b') - x('a')).toBeGreaterThanOrEqual(260)
    expect(x('next') - x('b')).toBeGreaterThanOrEqual(260)
    expect(overlapped.find(node => node.id === 'core-b')!.position.x).toBe(380)
    expect(toCore(body, graph, [], { ...graph, nodes: arranged }).draft.order).toEqual(body.draft.order)
})
it('places a newly added third branch after both existing branches', () => {
    const graph = fromCore(body, [])
    const p = graph.nodes.find(node => node.id === 'core-p')!
    const nodes = [...graph.nodes, { id: 'new', type: 'system' as const, position: { x: p.position.x, y: p.position.y + 210 }, data: { kind: 'system' as const, title: 'New request' } }]
    const edges = [...graph.edges, { id: 'new-edge', source: p.id, sourceHandle: 'branch-2', target: 'new', targetHandle: 'top', type: 'workflow-edge' as const }]
    const arranged = separateCoreBranches(nodes, edges)
    expect(arranged.find(node => node.id === 'new')!.position.x).toBeGreaterThan(arranged.find(node => node.id === 'core-b')!.position.x)
    const saved = toCore(body, graph, [], { ...graph, nodes: arranged, edges })
    expect(saved.draft.order[0].branches).toEqual([[{ alias: 'a' }], [{ alias: 'b' }], [{ alias: 'new' }]])
    expect(saved.draft.order[1]).toEqual({ alias: 'next' })
})
