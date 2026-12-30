import type { WorkflowNodeModel } from '@features/workflow/types/workflow.types'

// Only the editor view gets a derived label. Core references still use the original alias.
export function withCoreMethodLabel(node: WorkflowNodeModel): WorkflowNodeModel {
    const { methodConfig, labelEdited, subtitle } = node.data
    if (labelEdited || !methodConfig) return node
    if (node.type !== 'system' && !(node.type === 'connector' && subtitle === node.data.coreAlias)) return node

    const path = methodConfig.url.replace(/^https?:\/\/[^/?#]+/i, '').split(/[?#]/, 1)[0]
    const label = methodConfig.name || [methodConfig.method, path || '/'].join(' ')
    return { ...node, data: { ...node.data, subtitle: label } }
}
