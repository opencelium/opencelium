import { useMemo } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import type { CustomViewConfig, ViewNodeContent, ViewNodeShape, WorkflowCanvasViewMode } from '../workflowView.types';
import { buildViewElements, type ViewElementsInput } from './buildViewElements';
import { useViewBindings } from './useViewBindings';
import { useViewSystems } from './useViewSystems';
import type { VersionDiff } from './versionDiff';
import { makeRoomForNotes, rankLayout, swimlaneLayout, type ViewPoint, type ViewSpacing } from './viewLayout';
import { buildViewSteps, type ViewStep } from './viewSteps';
import type { ViewLane } from './viewElements.types';

// The Detail view shows a note as on the flow canvas, so its card leaves the comment out.
const DETAIL_CONTENT: Record<ViewNodeContent, boolean> = { logo: true, verb: true, url: true, links: true, comments: true };
const NO_CONTENT: Record<ViewNodeContent, boolean> = { logo: true, verb: false, url: false, links: false, comments: false };

const SPACING: Record<ViewNodeShape, Record<'normal' | 'compact', ViewSpacing>> = {
	card: { normal: { column: 290, row: 190 }, compact: { column: 250, row: 160 } },
	pill: { normal: { column: 250, row: 92 }, compact: { column: 215, row: 72 } },
	circle: { normal: { column: 175, row: 150 }, compact: { column: 140, row: 125 } },
};
const LANE_SPACING: ViewSpacing = { column: 210, row: 110 };

const shapeFor = (preferred: ViewNodeShape) => (step: ViewStep): ViewNodeShape =>
	step.kind === 'start' || (preferred === 'pill' && step.kind !== 'method') ? 'circle' : preferred;

const centreOf = (node: WorkflowNodeModel): ViewPoint => ({
	x: node.position.x + (node.measured?.width ?? 0) / 2,
	y: node.position.y + (node.measured?.height ?? 0) / 2,
});

type Params = {
	mode: WorkflowCanvasViewMode;
	custom: CustomViewConfig;
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	fieldBindings: readonly unknown[] | undefined;
	diff: VersionDiff | null;
	jointPicking: ViewElementsInput['jointPicking'];
};

export const useViewElements = ({ mode, custom, nodes, edges, fieldBindings, diff, jointPicking }: Params) => {
	const { t } = useI18n('workflow');
	const { systemOf } = useViewSystems(nodes, edges);
	const { summaryByNodeId, pairs } = useViewBindings(nodes, edges, fieldBindings);
	const steps = useMemo(() => buildViewSteps(nodes, edges), [nodes, edges]);

	return useMemo(() => {
		const isCustom = mode === 'custom';
		// Notes show where the cards offer their toggle: always in Detail, in a custom view when it shows comments.
		const hasNotes = mode === 'detail' || (isCustom && custom.content.comments);
		const preferredShape: ViewNodeShape = mode === 'detail' ? 'card' : mode === 'swimlanes' ? 'pill'
			: mode === 'versions' ? 'circle' : custom.shape;
		const density = isCustom ? custom.density : 'normal';
		const direction = isCustom ? custom.direction : 'horizontal';
		const removedSteps = mode === 'versions' && diff
			? buildViewSteps(diff.removed, []).map((step) => ({ ...step, order: steps.length + step.order }))
			: [];
		const allSteps = [...steps, ...removedSteps];

		let positions: Map<string, ViewPoint>;
		let lanes: ViewLane[] = [];
		if (mode === 'swimlanes') {
			const layout = swimlaneLayout(steps.map((step) => ({ id: step.id, order: step.order,
				laneKey: systemOf(step.id).key })), LANE_SPACING);
			positions = layout.positions;
			const width = (steps.length + 1) * LANE_SPACING.column;
			lanes = layout.lanes.map((lane) => ({
				system: systemOf(steps.find((step) => systemOf(step.id).key === lane.key)?.id ?? ''),
				x: -LANE_SPACING.column, y: (lane.index - 0.5) * LANE_SPACING.row,
				width, height: LANE_SPACING.row,
			}));
		} else {
			const graphPositions = new Map(allSteps.map((step) => [step.id, centreOf(step.node)]));
			positions = rankLayout(graphPositions, SPACING[preferredShape][density], direction);
			if (hasNotes) positions = makeRoomForNotes(positions, steps);
		}

		const { nodes: stepNodes, edges: viewEdges } = buildViewElements({
			steps: allSteps, positions, edges, removedEdges: mode === 'versions' ? diff?.removedEdges ?? [] : [],
			shapeOf: shapeFor(preferredShape),
			content: isCustom ? custom.content : mode === 'detail' ? DETAIL_CONTENT : NO_CONTENT,
			coloring: isCustom ? custom.coloring : mode === 'versions' ? 'none' : 'system',
			isCompact: density === 'compact', direction, isLaneRouting: mode === 'swimlanes',
			edgeMode: isCustom ? custom.edges : 'flow',
			systemOf, summaryByNodeId, pairs,
			diffById: diff?.statusById ?? new Map(),
			selectedIds: new Set(nodes.filter((node) => node.selected).map((node) => node.id)),
			branchLabels: { true: t('node.branchTrue'), continue: t('node.branchContinue') },
			hasNotes,
			jointPicking,
		});
		return { nodes: stepNodes, edges: viewEdges, lanes };
	}, [custom, diff, edges, jointPicking, mode, nodes, pairs, steps, summaryByNodeId, systemOf, t]);
};
