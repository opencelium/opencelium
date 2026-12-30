import { fireEvent, render, screen } from '@testing-library/react'
import { expect, it, vi } from 'vitest'
import type { ComponentProps, ReactNode } from 'react'
import { CoreWorkflow, type CoreSession } from '@entities/coreWorkflows/context'
import { IfOperatorNode } from './IfOperatorNode'

const connections = vi.hoisted(() => vi.fn())
vi.mock('@xyflow/react', () => ({
    Handle: () => null, Position: {}, useNodeConnections: connections, useUpdateNodeInternals: () => vi.fn(),
}))
vi.mock('@shared/i18n/hooks/useI18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('../NodeShell/NodeShell', () => ({ NodeShell: ({ children }: { children: ReactNode }) => children }))
vi.mock('../AggregatorBadge/AggregatorBadge', () => ({ AggregatorBadge: () => null }))

function operator(coreBranches?: number) {
    const onAddStep = vi.fn()
    const props = { id: 'op', data: { coreBranches, onAddStep } } as unknown as ComponentProps<typeof IfOperatorNode>
    return { onAddStep, node: <IfOperatorNode {...props} /> }
}

it('offers else only when empty and keeps Legacy controls unchanged', () => {
    const { node, onAddStep } = operator()
    const { rerender } = render(node)
    expect(screen.queryByRole('button')).toBeNull()
    connections.mockReturnValue([])
    const core = <CoreWorkflow.Provider value={{} as CoreSession}>{node}</CoreWorkflow.Provider>
    rerender(core)
    fireEvent.click(screen.getByRole('button', { name: 'else' }))
    expect(onAddStep).toHaveBeenCalledWith({ sourceNodeId: 'op', sourceHandle: 'branch-1', direction: 'bottom' })
})

it('offers the next parallel branch without duplicating occupied branches', () => {
    const { node, onAddStep } = operator(2)
    connections.mockReturnValue([{ sourceHandle: 'true' }, { sourceHandle: 'branch-1' }])
    render(<CoreWorkflow.Provider value={{} as CoreSession}>{node}</CoreWorkflow.Provider>)
    expect(screen.getByText('Parallel')).toBeInTheDocument()
    expect(screen.getAllByRole('button')).toHaveLength(1)
    fireEvent.click(screen.getByRole('button', { name: 'auth:wf.addBranch' }))
    expect(onAddStep).toHaveBeenCalledWith({ sourceNodeId: 'op', sourceHandle: 'branch-2', direction: 'bottom' })
})
