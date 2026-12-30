import { useEffect } from 'react'
import { render, screen } from '@testing-library/react'
import { beforeEach, expect, it, vi } from 'vitest'
import { CoreWorkflow, type CoreSession } from '@entities/coreWorkflows/context'
import { WorkflowNodeEditors } from './WorkflowNodeEditors'
import type { WorkflowNodeEditorsProps } from './WorkflowNodeEditors.types'
const mounted = vi.hoisted(() => vi.fn())
vi.mock('../request-editor/ResponseDialog/ResponseDialog', () => ({ ResponseDialog: () => null }))
vi.mock('../request-editor/MethodConfigDialog/MethodConfigDialog', () => ({ MethodConfigDialog: () => null }))
vi.mock('../condition-builder/ConditionBuilder', () => ({ ConditionBuilderDialog: () => null }))
vi.mock('../aggregator/AggregatorConfigDialog', () => ({ AggregatorConfigDialog: ({ open }: { open: boolean }) => { useEffect(() => { mounted() }, []); return <div data-testid="aggregator">{String(open)}</div> } }))
vi.mock('../change-connector/ChangeConnectorDialog', () => ({ ChangeConnectorDialog: () => null }))
vi.mock('../connector-image/ConnectorImageDialog', () => ({ ConnectorImageDialog: () => null }))
vi.mock('../../request-playground/ui/RequestPlaygroundDialog', () => ({ RequestPlaygroundDialog: () => null }))
vi.mock('../global-writes/GlobalWritesDialog', () => ({ GlobalWritesDialog: () => null }))
vi.mock('../../notification/ui/dialog/NotificationDialog', () => ({ NotificationDialog: () => null }))
const props = { aggregator: { open: false } } as WorkflowNodeEditorsProps
beforeEach(() => mounted.mockClear())
it('keeps the legacy aggregator mounted across opening and closing', () => {
    const { rerender } = render(<WorkflowNodeEditors {...props} />)
    expect(screen.getByTestId('aggregator')).toHaveTextContent('false')
    rerender(<WorkflowNodeEditors {...props} aggregator={{ ...props.aggregator, open: true }} />)
    expect(screen.getByTestId('aggregator')).toHaveTextContent('true')
    rerender(<WorkflowNodeEditors {...props} />)
    expect(screen.getByTestId('aggregator')).toHaveTextContent('false')
    expect(mounted).toHaveBeenCalledTimes(1)
})
it('does not initialize the unsupported legacy aggregator in Core', () => {
    render(<CoreWorkflow.Provider value={{} as CoreSession}><WorkflowNodeEditors {...props} /></CoreWorkflow.Provider>)
    expect(screen.queryByTestId('aggregator')).not.toBeInTheDocument()
    expect(mounted).not.toHaveBeenCalled()
})
