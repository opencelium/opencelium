import { useMemo } from 'react';
import { useEditorWindowContext } from '../../../../editor-window/EditorWindowContext';
import type { WorkflowNodeModel } from '../../../../types/workflow.types';
import { getDeclaredBodySample } from '../../body-editor/requestReferenceOptions';
import { buildLegacyConnection } from '../../legacyAdapter';
import { buildResponseFieldRows } from './responseFieldRows';
import { collectResponseUsages } from './responseUsages';

const NO_NODES: WorkflowNodeModel[] = [];

/** The step's sample response as rows, each with the later steps that read it. */
export function useResponseFieldRows(node: WorkflowNodeModel) {
	const context = useEditorWindowContext();
	const nodes = context?.nodes ?? NO_NODES;
	const edges = context?.edges;
	const fieldBindings = context?.fieldBindings;
	return useMemo(() => {
		const method = buildLegacyConnection(nodes).fromConnector.method.find((item) => item.id === node.id);
		const sample = getDeclaredBodySample(method, '$');
		const usages = collectResponseUsages(nodes, edges ?? [], fieldBindings, node.id);
		return { rows: buildResponseFieldRows(sample, usages), hasSample: sample !== undefined };
	}, [edges, fieldBindings, node.id, nodes]);
}
