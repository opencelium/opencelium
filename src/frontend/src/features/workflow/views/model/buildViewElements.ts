import type { WorkflowEdgeModel } from '../../types/workflow.types';
import type { NodeBindingSummary } from '../../lens/bindingLens.types';
import type { ViewColoring, ViewDirection, ViewEdges, ViewNodeContent, ViewNodeShape,
	VersionDiffStatus } from '../workflowView.types';
import type { ViewBindingPair } from './useViewBindings';
import type { ViewSystem } from './useViewSystems';
import { NOTE_GAP, type ViewPoint } from './viewLayout';
import type { ViewStep } from './viewSteps';
import type { JointTargetVerdict } from '../../utils/jumpValidator';
import type { ViewEdgeModel, ViewJointMark, ViewNodeModel } from './viewElements.types';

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
	/** Open notes are drawn above their step's card, as the flow canvas does. */
	hasNotes: boolean;
	/** The jump being drawn, if any: its source and what each step would make as its target. */
	jointPicking: { sourceId: string; verdicts: ReadonlyMap<string, JointTargetVerdict> } | null;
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

/** A method's jump to a later one, drawn like the flow canvas draws it: in the success colour. */
const jumpEdgesOf = (input: ViewElementsInput, visible: ReadonlySet<string>): ViewEdgeModel[] =>
	input.steps.flatMap((step) => {
		const target = step.node.data.jump;
		if (!target || !visible.has(step.id) || !visible.has(target)) return [];
		return [{
			id: `view-jump-${step.id}`,
			source: step.id,
			target,
			type: 'default',
			sourceHandle: 'right',
			targetHandle: 'left',
			className: 'workflowViewEdge workflowViewJumpEdge',
			selectable: false,
		}];
	});

const jointMarkOf = (stepId: string, input: ViewElementsInput): ViewJointMark | null => {
	const picking = input.jointPicking;
	if (!picking) return null;
	if (stepId === picking.sourceId) return { kind: 'source' };
	const verdict = picking.verdicts.get(stepId);
	if (!verdict) return null;
	if (verdict.valid) return { kind: 'candidate' };
	const blocking = verdict.blockingNodeId ? input.steps.find((step) => step.id === verdict.blockingNodeId) : undefined;
	return { kind: 'invalid', reason: verdict.reason, blockingLabel: blocking?.label || undefined };
};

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
				joint: jointMarkOf(step.id, input),
			},
		}];
	});
	const visible = new Set(nodes.map((node) => node.id));
	const edges = [
		...(input.edgeMode === 'links' ? [] : flowEdgesOf(input, visible)),
		...(input.edgeMode === 'links' ? [] : jumpEdgesOf(input, visible)),
		...(input.edgeMode === 'flow' ? [] : linkEdgesOf(input, visible)),
	];
	return { nodes: input.hasNotes ? [...nodes, ...notesOf(input)] : nodes, edges };
};

/** About half a card's height: the note's bottom edge sits this far above the card's centre, plus a gap. */
const CARD_HALF_HEIGHT = 48;

const notesOf = (input: ViewElementsInput): ViewNodeModel[] => input.steps.flatMap((step) => {
	const position = input.positions.get(step.id);
	if (!position || !step.comment || step.comment.isCollapsed) return [];
	const { nodeId, text, size } = step.comment;
	return [{
		id: nodeId,
		type: 'view-comment',
		position: { x: position.x, y: position.y - CARD_HALF_HEIGHT - NOTE_GAP - size.height / 2 },
		width: size.width,
		height: size.height,
		selected: input.selectedIds.has(nodeId),
		connectable: false,
		className: 'nopan',
		data: { anchorId: step.id, commentNodeId: nodeId, text },
	}];
});
