import { memo, useMemo, type MouseEvent as ReactMouseEvent, type ReactNode } from 'react';
import { Background, Controls, Panel, ReactFlow, ReactFlowProvider, ViewportPortal,
	type FitViewOptions } from '@xyflow/react';
import type { WorkflowContextMenu, WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import type { CustomViewConfig, WorkflowCanvasViewMode } from '../workflowView.types';
import type { VersionDiff } from '../model/versionDiff';
import { useViewElements } from '../model/useViewElements';
import { labelOf } from '../model/viewSteps';
import { createMethodLabelByColor, ReferenceSourceContext } from '../../components/reference-chip/ReferenceSourceContext';
import type { ViewEdgeModel, ViewNodeModel } from '../model/viewElements.types';
import { ViewLaneBand, ViewStepNode } from './ViewStepNode';
import { useViewNodeState } from './useViewNodeState';
import { ViewCommentNode } from './ViewCommentNode';
import { JointPickingBar } from '../../components/WorkflowCanvas/JointPickingBar';
import { ViewStepActionsContext, type ViewCommentActions, type ViewJoints, type ViewStepActions } from './ViewStepActionsContext';
import type { ViewEditorTarget } from '../model/viewEditorTargets';

const viewNodeTypes = { 'view-step': memo(ViewStepNode), 'view-comment': memo(ViewCommentNode) };
const NODE_ORIGIN: [number, number] = [0.5, 0.5];
// Clear of the page header above, the logs bar below, the side panels and — for
// swimlanes — the band labels left of the first step.
const fitViewOptionsFor = (mode: WorkflowCanvasViewMode): FitViewOptions => ({
	maxZoom: 1.1,
	padding: {
		top: '90px',
		bottom: '80px',
		left: mode === 'swimlanes' ? '200px' : '40px',
		right: mode === 'custom' || mode === 'versions' ? '340px' : '40px',
	},
});

export type WorkflowViewCanvasProps = {
	mode: WorkflowCanvasViewMode;
	custom: CustomViewConfig;
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	fieldBindings?: readonly unknown[];
	diff: VersionDiff | null;
	isEditLocked: boolean;
	onSelectNode: (nodeId: string | null) => void;
	onNodeDoubleClick?: (event: ReactMouseEvent, node: WorkflowNodeModel) => void;
	onOpenContextMenu?: (menu: WorkflowContextMenu | null) => void;
	/** The notes' actions; null while the graph can't be edited. */
	comments: ViewCommentActions | null;
	/** Jumps between methods; null while the graph can't be edited. */
	joints: ViewJoints | null;
	/** Right-click on a step: show it in a popover; false falls back to the context menu. */
	onPeekStep?: (node: WorkflowNodeModel) => boolean;
	onOpenEditor: (nodeId: string, target: ViewEditorTarget) => void;
	children?: ReactNode;
};

/** A step of the live graph, as opposed to one only an older version has. */
const liveNodeOf = (node: ViewNodeModel, diff: VersionDiff | null) =>
	node.type === 'view-step' && diff?.statusById.get(node.id) !== 'removed' ? node.data.step.node : null;

/**
 * The read-only views. They rearrange and annotate the graph but never move,
 * add or connect a step, so the editable flow stays the only place the graph's
 * shape changes — selecting, opening and the context menu work the same here.
 */
export function WorkflowViewCanvas({ mode, custom, nodes, edges, fieldBindings, diff, isEditLocked,
	onSelectNode, onNodeDoubleClick, onOpenContextMenu, onOpenEditor, onPeekStep, comments, joints, children }: WorkflowViewCanvasProps) {
	const jointSourceId = joints?.sourceId ?? null;
	const jointVerdicts = joints?.verdicts;
	const jointPicking = useMemo(() => jointSourceId && jointVerdicts
		? { sourceId: jointSourceId, verdicts: jointVerdicts } : null, [jointSourceId, jointVerdicts]);
	const elements = useViewElements({ mode, custom, nodes, edges, fieldBindings, diff, jointPicking });
	const layoutKey = mode === 'custom' ? `${mode}-${custom.shape}-${custom.density}-${custom.direction}` : mode;
	// Only the Detail view lets steps be moved; the others are arranged by their layout.
	const isMovable = mode === 'detail' && !isEditLocked;
	const { viewNodes, onNodesChange } = useViewNodeState(layoutKey, elements.nodes, isMovable);

	// Lets condition chips name the step they read from, as the editors' chips do.
	const methodLabel = useMemo(() => createMethodLabelByColor(nodes.map((node) =>
		({ color: node.data.color, label: labelOf(node) }))), [nodes]);

	const stepActions = useMemo<ViewStepActions>(() => ({
		isEditLocked,
		onOpenEditor,
		onOpenMenu: (node, x, y) => onOpenContextMenu?.({ nodeId: node.id, x, y, kind: node.type }),
		comments: isEditLocked ? null : comments,
		joints: isEditLocked ? null : joints,
	}), [comments, isEditLocked, joints, onOpenContextMenu, onOpenEditor]);

	const handleNodeClick = (_: ReactMouseEvent, node: ViewNodeModel) => {
		// A note is selected as itself, which shows its delete button.
		if (node.type === 'view-comment') return onSelectNode(node.id);
		// While a jump is drawn, a click picks its target, as on the flow canvas.
		if (jointPicking) {
			if (jointPicking.verdicts.get(node.id)?.valid) joints?.onConfirm(node.id);
			return;
		}
		const live = liveNodeOf(node, diff);
		if (live) onSelectNode(live.id);
	};
	const handleNodeDoubleClick = (event: ReactMouseEvent, node: ViewNodeModel) => {
		const live = liveNodeOf(node, diff);
		if (live && !isEditLocked && !jointPicking) onNodeDoubleClick?.(event, live);
	};
	const handleNodeContextMenu = (event: ReactMouseEvent, node: ViewNodeModel) => {
		event.preventDefault();
		const live = liveNodeOf(node, diff);
		if (!live || live.type === 'start' || jointPicking) return;
		onSelectNode(live.id);
		if (!isEditLocked && onPeekStep?.(live)) return;
		onOpenContextMenu?.({ nodeId: live.id, x: event.clientX, y: event.clientY, kind: live.type });
	};

	// Its own provider: main.tsx wraps the app in one, and sharing it would put the
	// view's nodes into the flow canvas' store (its minimap reads from there).
	return <div className='workflowViewCanvas' data-testid={`workflow-view-canvas-${mode}`}>
		<ReactFlowProvider>
		<ReferenceSourceContext.Provider value={methodLabel}>
		<ViewStepActionsContext.Provider value={stepActions}>
		<ReactFlow<ViewNodeModel, ViewEdgeModel>
			key={layoutKey}
			nodes={viewNodes}
			edges={elements.edges}
			onNodesChange={onNodesChange}
			nodeTypes={viewNodeTypes}
			nodeOrigin={NODE_ORIGIN}
			proOptions={{ hideAttribution: true }}
			fitView
			fitViewOptions={fitViewOptionsFor(mode)}
			minZoom={0.2}
			nodesDraggable={isMovable}
			nodesConnectable={false}
			elementsSelectable
			onNodeClick={handleNodeClick}
			onNodeDoubleClick={handleNodeDoubleClick}
			onNodeContextMenu={handleNodeContextMenu}
			onPaneClick={() => onSelectNode(null)}
			deleteKeyCode={null}
			panOnDrag
			zoomOnScroll
			// A double-click opens the step's editor, as on the flow canvas.
			zoomOnDoubleClick={false}
		>
			<Background gap={16} size={1} />
			{elements.lanes.length > 0 && <ViewportPortal>
				{elements.lanes.map((lane) => <ViewLaneBand key={lane.system.key} lane={lane} />)}
			</ViewportPortal>}
			<Panel position='top-left' className='canvasTopLeftPanel'>
				<Controls className='workflowControls' showInteractive={false} />
			</Panel>
			{jointPicking && <JointPickingBar verdicts={joints?.verdicts} onCancel={joints?.onCancel} />}
			{children}
		</ReactFlow>
		</ViewStepActionsContext.Provider>
		</ReferenceSourceContext.Provider>
		</ReactFlowProvider>
	</div>;
}
