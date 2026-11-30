import type { WorkflowEdgeModel } from '../../types/workflow.types';
import type { NodeBindingSummary } from '../../lens/bindingLens.types';
import type { ViewColoring, ViewDirection, ViewEdges, ViewNodeContent, ViewNodeShape,
	VersionDiffStatus } from '../workflowView.types';
import type { ViewBindingPair } from './useViewBindings';
import type { ViewSystem } from './useViewSystems';
import type { ViewPoint } from './viewLayout';
import type { ViewStep } from './viewSteps';
import type { ViewEdgeModel, ViewNodeModel } from './viewElements.types';

export type ViewElementsInput = {
	steps: ViewStep[];
	positions: ReadonlyMap<string, ViewPoint>;
	edges: WorkflowEdgeModel[];
	/** An older version's edges to steps it alone has, drawn dashed in the error colour. */
	removedEdges: WorkflowEdgeModel[];
	shapeOf: (step: ViewStep) => ViewNodeShape;
	content: Record<ViewNodeContent, boolean>;
	coloring: ViewColoring;
	isCompact: boolean;
	direction: ViewDirection;
	/** Swimlanes route every edge left to right: a branch moves to another band, not downwards. */
	isLaneRouting: boolean;
	edgeMode: ViewEdges;
	systemOf: (nodeId: string) => ViewSystem;
	summaryByNodeId: ReadonlyMap<string, NodeBindingSummary>;
	pairs: ViewBindingPair[];
	diffById: ReadonlyMap<string, VersionDiffStatus>;
	selectedIds: ReadonlySet<string>;
	branchLabels: { true: string; continue: string };
};

const STATUS_ACCENT: Record<string, string> = {
	UP: 'var(--color-status-success-fg)',
	AUTH_FAILED: 'var(--color-status-warning-fg)',
	DOWN: 'var(--color-status-error-fg)',
};

const accentOf = (step: ViewStep, coloring: ViewColoring, system: ViewSystem) => {
	if (coloring === 'none') return null;
	if (coloring === 'system') return system.color;
	const status = step.node.data.connector?.status;
	return status ? STATUS_ACCENT[status] ?? 'var(--color-border-strong)' : 'var(--color-border-strong)';
};

const isBranchHandle = (handle: string | null | undefined) => handle === 'true' || handle === 'bottom';

const handlesOf = (edge: WorkflowEdgeModel, direction: ViewDirection, isLaneRouting: boolean) => {
	const isBranch = !isLaneRouting && isBranchHandle(edge.sourceHandle);
	const downwards = isBranch !== (direction === 'vertical');
	return downwards ? { sourceHandle: 'bottom', targetHandle: 'top' } : { sourceHandle: 'right', targetHandle: 'left' };
};

const flowEdgesOf = (input: ViewElementsInput, visible: ReadonlySet<string>): ViewEdgeModel[] =>
	[...input.edges.map((edge) => ({ edge, isRemoved: false })),
		...input.removedEdges.map((edge) => ({ edge, isRemoved: true }))]
		.filter(({ edge }) => !edge.data?.joint && visible.has(edge.source) && visible.has(edge.target))
		.map(({ edge, isRemoved }) => ({
			id: `view-${isRemoved ? 'removed-' : ''}${edge.id}`,
			source: edge.source,
			target: edge.target,
			type: 'smoothstep',
			...handlesOf(edge, input.direction, input.isLaneRouting),
			label: edge.sourceHandle === 'true' ? input.branchLabels.true
				: edge.sourceHandle === 'false' ? input.branchLabels.continue : undefined,
			className: isRemoved ? 'workflowViewEdge workflowViewRemovedEdge' : 'workflowViewEdge',
			selectable: false,
		}));

const linkEdgesOf = (input: ViewElementsInput, visible: ReadonlySet<string>): ViewEdgeModel[] =>
	input.pairs
		.filter((pair) => visible.has(pair.providerId) && visible.has(pair.consumerId))
		.map((pair) => ({
			id: `view-link-${pair.providerId}-${pair.consumerId}`,
			source: pair.providerId,
			target: pair.consumerId,
			sourceHandle: 'link-out',
			targetHandle: 'link-in',
			type: 'default',
			label: String(pair.count),
			className: 'workflowViewEdge workflowViewLinkEdge',
			style: { stroke: input.systemOf(pair.providerId).color },
			data: { isLink: true },
			selectable: false,
		}));

export const buildViewElements = (input: ViewElementsInput): { nodes: ViewNodeModel[]; edges: ViewEdgeModel[] } => {
	const nodes: ViewNodeModel[] = input.steps.flatMap((step) => {
		const position = input.positions.get(step.id);
		if (!position) return [];
		const system = input.systemOf(step.id);
		return [{
			id: step.id,
			type: 'view-step',
			position,
			selected: input.selectedIds.has(step.id),
			draggable: false,
			connectable: false,
			// xyflow marks only draggable nodes `nopan`; without it a press on a step
			// starts a pane pan, which swallows the double-click that opens it.
			className: 'nopan',
			data: {
				step,
				shape: input.shapeOf(step),
				content: input.content,
				system,
				accent: accentOf(step, input.coloring, system),
				summary: input.summaryByNodeId.get(step.id) ?? null,
				diff: input.diffById.get(step.id) ?? null,
				isCompact: input.isCompact,
				direction: input.direction,
			},
		}];
	});
	const visible = new Set(nodes.map((node) => node.id));
	const edges = [
		...(input.edgeMode === 'links' ? [] : flowEdgesOf(input, visible)),
		...(input.edgeMode === 'flow' ? [] : linkEdgesOf(input, visible)),
	];
	return { nodes, edges };
};
