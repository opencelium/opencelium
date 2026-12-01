import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import { buildWorkflowIndexes } from '../../api/connectionPayload';
import { COMMENT_NODE_SIZE } from '../../utils/graph.constants';

export type ViewStepKind = 'start' | 'method' | 'if' | 'loop';

/** How the step is entered: an If's true branch, its continue edge, or a loop body. */
export type ViewStepBranch = 'true' | 'continue' | 'loop';

export type ViewStepComment = {
	nodeId: string;
	text: string;
	isCollapsed: boolean;
	size: { width: number; height: number };
};

export type ViewStep = {
	id: string;
	node: WorkflowNodeModel;
	kind: ViewStepKind;
	/** Method label as the canvas shows it; empty for operators, which are named by kind. */
	label: string;
	/** Nesting inside operators: 0 on the main chain. */
	depth: number;
	/** Position in execution order, the start node being 0. */
	order: number;
	branch: ViewStepBranch | null;
	verb: string | null;
	url: string | null;
	/** An operator's condition expression, or a loop's iterated reference. */
	condition: string | null;
	/** The note attached to the step: its own node, text and whether it is minimized. */
	comment: ViewStepComment | null;
};

const kindOf = (node: WorkflowNodeModel): ViewStepKind | null => {
	switch (node.type) {
		case 'start': return 'start';
		case 'if': return 'if';
		case 'loop': return 'loop';
		case 'connector':
		case 'system':
		case 'trigger-connection':
		case 'notification': return 'method';
		case 'comment': return null;
		default: {
			const _exhaustive: never = node;
			return _exhaustive;
		}
	}
};

// Mirrors the label each node renderer puts under its own node.
export const labelOf = (node: WorkflowNodeModel) => {
	const { data } = node;
	if (node.type === 'system' && !data.labelEdited) {
		return data.methodConfig?.method || data.subtitle || data.title;
	}
	return data.subtitle || data.title;
};

const branchOf = (incoming: WorkflowEdgeModel | undefined): ViewStepBranch | null => {
	switch (incoming?.sourceHandle) {
		case 'true': return 'true';
		case 'false': return 'continue';
		case 'bottom': return 'loop';
		default: return null;
	}
};

const conditionOf = (node: WorkflowNodeModel) => {
	const config = node.data.conditionConfig;
	if (!config) return null;
	if (node.type === 'loop') return config.iterator ? `${config.iterator} · ${config.expression}` : config.expression || null;
	return config.expression || null;
};

/**
 * The graph's steps in execution order — the order the backend runs them in,
 * taken from the same tree-path indices the save payload uses. Steps the walk
 * cannot reach (a detached branch) follow at the end, so a view never hides one.
 */
export const buildViewSteps = (nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[]): ViewStep[] => {
	const indexes = buildWorkflowIndexes(nodes, edges);
	const nodeById = new Map(nodes.map((node) => [node.id, node]));
	const commentByAnchor = new Map(nodes.flatMap((node) => node.data.comment
		? [[node.data.comment.anchorNodeId, { nodeId: node.id, text: node.data.comment.text,
			isCollapsed: !!node.data.comment.collapsed, size: { width: node.width ?? COMMENT_NODE_SIZE.width,
				height: node.height ?? COMMENT_NODE_SIZE.height } }] as const] : []));
	const incomingByTarget = new Map(edges.filter((edge) => !edge.data?.joint)
		.map((edge) => [edge.target, edge]));

	const startIds = nodes.filter((node) => node.type === 'start').map((node) => node.id);
	const orderedIds = [...startIds, ...indexes.keys()];
	const reached = new Set(orderedIds);
	nodes.forEach((node) => {
		if (!reached.has(node.id)) orderedIds.push(node.id);
	});

	return orderedIds.flatMap((id) => {
		const node = nodeById.get(id);
		const kind = node ? kindOf(node) : null;
		if (!node || !kind) return [];
		const index = indexes.get(id);
		return [{
			id,
			node,
			kind,
			label: kind === 'method' || kind === 'start' ? labelOf(node) : '',
			depth: index ? index.split('_').length - 1 : 0,
			order: 0,
			branch: branchOf(incomingByTarget.get(id)),
			verb: kind === 'method' ? node.data.methodConfig?.method ?? null : null,
			url: kind === 'method' ? node.data.methodConfig?.url || null : null,
			condition: kind === 'if' || kind === 'loop' ? conditionOf(node) : null,
			comment: commentByAnchor.get(id) ?? null,
		}];
	}).map((step, order) => ({ ...step, order }));
};
