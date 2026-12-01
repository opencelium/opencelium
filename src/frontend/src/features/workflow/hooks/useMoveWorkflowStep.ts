import type { Dispatch, SetStateAction } from 'react';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../types/workflow.types';
import type { UseWorkflowPageOptions } from '../drag-drop/workflowPage.types';
import type { DropTarget } from '../utils/graph.dragDrop.types';
import { moveOrCopyWorkflowNodes } from '../utils/graph.dragDrop';
import { sanitizeGraphEdges, sanitizeGraphNodes } from '../drag-drop/workflowPageGraph.utils';
import { pruneInvalidJoints } from '../utils/jumpValidator';

type Params = {
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	setNodes: Dispatch<SetStateAction<WorkflowNodeModel[]>>;
	setEdges: Dispatch<SetStateAction<WorkflowEdgeModel[]>>;
	options: UseWorkflowPageOptions;
	onJointsRemoved: (count: number) => void;
};

/**
 * Moves a step, with the steps inside it, to a place picked outside the canvas
 * (the list view). Same rules as a drop on the canvas: references the move
 * breaks are confirmed and cleaned, and jumps it makes illegal are dropped.
 */
export const useMoveWorkflowStep = ({ nodes, edges, setNodes, setEdges, options, onJointsRemoved }: Params) =>
	async (sourceNodeId: string, target: DropTarget) => {
		const source = nodes.find((node) => node.id === sourceNodeId);
		if (!source || source.type === 'start' || source.type === 'comment') return false;
		const args = { sourceNodeId, target, mode: 'move' as const, nodes, edges, fieldBindings: options.fieldBindings };
		let result = moveOrCopyWorkflowNodes(args);
		if (result.invalidReferences.length > 0) {
			const accepted = await options.confirmDependencyDrop?.(result.invalidReferences);
			if (!accepted) return false;
			result = moveOrCopyWorkflowNodes({ ...args, cleanInvalid: true });
		}
		const movedNodes = sanitizeGraphNodes(result.nodes.map((node) =>
			({ ...node, selected: node.id === sourceNodeId })));
		const movedEdges = sanitizeGraphEdges(movedNodes, result.edges);
		const joints = pruneInvalidJoints(movedNodes, movedEdges, result.fieldBindings);
		if (joints.removedSourceIds.length > 0) onJointsRemoved(joints.removedSourceIds.length);
		setNodes(joints.nodes);
		setEdges(movedEdges);
		options.onFieldBindingsChange?.(result.fieldBindings);
		return true;
	};
