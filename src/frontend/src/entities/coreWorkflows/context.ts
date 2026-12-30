import { createContext, useContext } from 'react'
import type { Connector } from '../connector/model/types'
import type { PickerItem } from '../globalVariable/model/types'
import type { WorkflowConnectionState as State } from '@features/workflow/api/connectionMapper'
import type { WorkflowIssue } from '@features/workflow/problems/workflowProblems'
export type Catalog = (Connector & { key: string })[]
export type CoreSession = {
    initial: State
    connectors: Catalog
    invokers: Connector['invoker'][]
    variables: PickerItem[]
    issues: { errors: WorkflowIssue[]; warnings: WorkflowIssue[]; notices: WorkflowIssue[] }
    save: (
        meta: Pick<State, 'title' | 'description'>,
        nodes: State['nodes'],
        edges: State['edges'],
        bindings: State['fieldBindings'] | undefined,
        open: () => void,
        mode?: 'full' | 'partial',
    ) => Promise<void>
}
export const CoreWorkflow = createContext<CoreSession | undefined>(undefined)
export const useCoreWorkflow = () => useContext(CoreWorkflow)
