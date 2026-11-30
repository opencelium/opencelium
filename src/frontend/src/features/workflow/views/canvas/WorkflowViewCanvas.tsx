import { memo, type MouseEvent as ReactMouseEvent, type ReactNode } from 'react';
import { Background, Controls, Panel, ReactFlow, ReactFlowProvider, ViewportPortal,
	type FitViewOptions } from '@xyflow/react';
import type { WorkflowContextMenu, WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import type { CustomViewConfig, WorkflowCanvasViewMode } from '../workflowView.types';
import type { VersionDiff } from '../model/versionDiff';
import { useViewElements } from '../model/useViewElements';
import type { ViewEdgeModel, ViewNodeModel } from '../model/viewElements.types';
import { ViewLaneBand, ViewStepNode } from './ViewStepNode';

const viewNodeTypes = { 'view-step': memo(ViewStepNode) };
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
	children?: ReactNode;
};

/** A step of the live graph, as opposed to one only an older version has. */
const liveNodeOf = (node: ViewNodeModel, diff: VersionDiff | null) =>
	diff?.statusById.get(node.id) !== 'removed' ? node.data.step.node : null;

/**
 * The read-only views. They rearrange and annotate the graph but never move,
 * add or connect a step, so the editable flow stays the only place the graph's
 * shape changes — selecting, opening and the context menu work the same here.
 */
export function WorkflowViewCanvas({ mode, custom, nodes, edges, fieldBindings, diff, isEditLocked,
	onSelectNode, onNodeDoubleClick, onOpenContextMenu, children }: WorkflowViewCanvasProps) {
	const elements = useViewElements({ mode, custom, nodes, edges, fieldBindings, diff });
	const layoutKey = mode === 'custom' ? `${mode}-${custom.shape}-${custom.density}-${custom.direction}` : mode;

	const handleNodeClick = (_: ReactMouseEvent, node: ViewNodeModel) => {
		const live = liveNodeOf(node, diff);
		if (live) onSelectNode(live.id);
	};
	const handleNodeDoubleClick = (event: ReactMouseEvent, node: ViewNodeModel) => {
		const live = liveNodeOf(node, diff);
		if (live && !isEditLocked) onNodeDoubleClick?.(event, live);
	};
	const handleNodeContextMenu = (event: ReactMouseEvent, node: ViewNodeModel) => {
		event.preventDefault();
		const live = liveNodeOf(node, diff);
		if (!live || live.type === 'start') return;
		onSelectNode(live.id);
		onOpenContextMenu?.({ nodeId: live.id, x: event.clientX, y: event.clientY, kind: live.type });
	};

	// Its own provider: main.tsx wraps the app in one, and sharing it would put the
	// view's nodes into the flow canvas' store (its minimap reads from there).
	return <div className='workflowViewCanvas' data-testid={`workflow-view-canvas-${mode}`}>
		<ReactFlowProvider>
		<ReactFlow<ViewNodeModel, ViewEdgeModel>
			key={layoutKey}
			nodes={elements.nodes}
			edges={elements.edges}
			nodeTypes={viewNodeTypes}
			nodeOrigin={NODE_ORIGIN}
			proOptions={{ hideAttribution: true }}
			fitView
			fitViewOptions={fitViewOptionsFor(mode)}
			minZoom={0.2}
			nodesDraggable={false}
			nodesConnectable={false}
			elementsSelectable
			onNodeClick={handleNodeClick}
			onNodeDoubleClick={handleNodeDoubleClick}
			onNodeContextMenu={handleNodeContextMenu}
			onPaneClick={() => onSelectNode(null)}
			deleteKeyCode={null}
			panOnDrag
			zoomOnScroll
		>
			<Background gap={16} size={1} />
			{elements.lanes.length > 0 && <ViewportPortal>
				{elements.lanes.map((lane) => <ViewLaneBand key={lane.system.key} lane={lane} />)}
			</ViewportPortal>}
			<Panel position='top-left' className='canvasTopLeftPanel'>
				<Controls className='workflowControls' showInteractive={false} />
			</Panel>
			{children}
		</ReactFlow>
		</ReactFlowProvider>
	</div>;
}
