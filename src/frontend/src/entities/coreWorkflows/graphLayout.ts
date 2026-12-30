import type { WorkflowEdgeModel, WorkflowNodeModel } from '@features/workflow/types/workflow.types'

export function labelCoreEdges(nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[]): WorkflowEdgeModel[] {
    const byId = new Map(nodes.map(node => [node.id, node]))
    return edges.map(edge => {
        const source = byId.get(edge.source)
        const handle = edge.sourceHandle
        let label: string | undefined
        if (source?.type === 'if') {
            if (handle === 'true') label = source.data.coreBranches ? '1' : 'true'
            else if (handle?.startsWith('branch-')) label = source.data.coreBranches ? String(Number(handle.slice(7)) + 1) : 'Else'
        }
        return { ...edge, data: { ...edge.data, coreBranchLabel: label } }
    })
}

export function separateCoreBranches(nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[]): WorkflowNodeModel[] {
    const positions = new Map(nodes.map(node => [node.id, { ...node.position }]))
    const children = (source: string, handle: string) => edges.find(edge => edge.source === source && edge.sourceHandle === handle)?.target
    const descendants = (id: string): Set<string> => {
        const found = new Set<string>()
        const stack = [id]
        while (stack.length) {
            const current = stack.pop()!
            if (found.has(current)) continue
            found.add(current)
            for (const edge of edges) if (edge.source === current) stack.push(edge.target)
        }
        return found
    }
    const shift = (ids: Set<string>, x: number) => {
        if (x <= 0) return
        for (const id of ids) {
            const point = positions.get(id)
            if (point) point.x += x
        }
    }
    const arranged = new Set<string>()
    const arrange = (id: string) => {
        if (arranged.has(id)) return
        arranged.add(id)
        for (const edge of edges) if (edge.source === id) arrange(edge.target)
        const node = nodes.find(node => node.id === id)
        if (!node || !['if', 'loop'].includes(node.type ?? '')) return
        const handles = node.type === 'loop' ? ['bottom'] : ['true', ...edges.filter(edge => edge.source === id && edge.sourceHandle?.startsWith('branch-')).map(edge => edge.sourceHandle!).sort((a, b) => Number(a.slice(7)) - Number(b.slice(7)))]
        let right = positions.get(id)!.x - 260
        for (const handle of handles) {
            const child = children(id, handle)
            if (!child) { right += 260; continue }
            const ids = descendants(child)
            const xs = [...ids].flatMap(id => positions.has(id) ? [positions.get(id)!.x] : [])
            if (!xs.length) continue
            const delta = Math.max(0, right + 260 - Math.min(...xs))
            shift(ids, delta)
            right = Math.max(...xs) + delta
        }
        const next = children(id, node.type === 'loop' ? 'right' : 'false')
        if (next) {
            const ids = descendants(next)
            const xs = [...ids].flatMap(id => positions.has(id) ? [positions.get(id)!.x] : [])
            if (xs.length) shift(ids, right + 260 - Math.min(...xs))
        }
    }
    for (const node of nodes) arrange(node.id)
    return nodes.map(node => {
        const point = positions.get(node.id)!
        return point.x === node.position.x ? node : { ...node, position: point }
    })
}
