import { useMemo } from 'react';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import { buildBindingGraph } from '../../lens/buildBindingGraph';
import { buildNodeBindingSummaries } from '../../lens/bindingFocus';

/** All field links from one method into another, collapsed into one arc. */
export type ViewBindingPair = { providerId: string; consumerId: string; count: number };

/** Field-link counts per method plus the method-to-method pairs, from the same graph the binding lens reads. */
export const useViewBindings = (nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[],
	fieldBindings: readonly unknown[] | undefined) =>
	useMemo(() => {
		const graph = buildBindingGraph(nodes, edges, fieldBindings);
		const counts = new Map<string, ViewBindingPair>();
		graph.bindings.forEach((binding) => {
			const providerId = binding.provider.nodeId;
			const consumerId = binding.consumer.nodeId;
			if (binding.invalidReason || !providerId || !consumerId || providerId === consumerId) return;
			const key = `${providerId}->${consumerId}`;
			const pair = counts.get(key) ?? { providerId, consumerId, count: 0 };
			counts.set(key, { ...pair, count: pair.count + 1 });
		});
		return { summaryByNodeId: buildNodeBindingSummaries(graph), pairs: [...counts.values()] };
	}, [edges, fieldBindings, nodes]);
