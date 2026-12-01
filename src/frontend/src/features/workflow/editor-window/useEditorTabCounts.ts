import { useMemo } from 'react';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../types/workflow.types';
import { buildBindingGraph } from '../lens/buildBindingGraph';
import type { ViewEditorTarget } from '../views/model/viewEditorTargets';

/** How many field links fill the step's body and its headers — the counts on those tabs. */
export const useEditorTabCounts = (nodeId: string | null, nodes: WorkflowNodeModel[],
	edges: WorkflowEdgeModel[] | undefined, fieldBindings: readonly unknown[] | undefined) =>
	useMemo<Partial<Record<ViewEditorTarget, number>>>(() => {
		if (!nodeId) return {};
		const counts: Partial<Record<ViewEditorTarget, number>> = {};
		buildBindingGraph(nodes, edges ?? [], fieldBindings).bindings.forEach(({ consumer }) => {
			if (consumer.nodeId !== nodeId) return;
			const tab: ViewEditorTarget | null = consumer.messageProperty === 'body' ? 'body'
				: consumer.messageProperty === 'header' ? 'header' : null;
			if (tab) counts[tab] = (counts[tab] ?? 0) + 1;
		});
		return counts;
	}, [edges, fieldBindings, nodeId, nodes]);
