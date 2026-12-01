import { useCallback } from 'react';
import type { MouseEvent as ReactMouseEvent } from 'react';
import type { NodeChange } from '@xyflow/react';
import type { WorkflowContextMenu, WorkflowEdgeModel, WorkflowNodeModel } from '../types/workflow.types';
import type { HistoryVersionItem } from '../types/history.types';
import { useTestRun } from '../test-run/useTestRun';
import { WorkflowViewCanvas } from './canvas/WorkflowViewCanvas';
import { CustomViewPanel } from './custom/CustomViewPanel';
import { WorkflowStepList } from './list/WorkflowStepList';
import type { ViewEditorTarget } from './model/viewEditorTargets';
import type { ViewCommentActions, ViewJoints } from './canvas/ViewStepActionsContext';
import { useVersionDiff } from './versions/useVersionDiff';
import { VersionComparePanel } from './versions/VersionComparePanel';
import { useWorkflowViewStore } from './workflowViewStore';
import type { DropTarget } from '../utils/graph.dragDrop.types';

export type WorkflowViewHostProps = {
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	fieldBindings?: readonly unknown[];
	onNodesChange: (changes: NodeChange<WorkflowNodeModel>[]) => void;
	onNodeDoubleClick?: (event: ReactMouseEvent, node: WorkflowNodeModel) => void;
	onOpenContextMenu?: (menu: WorkflowContextMenu | null) => void;
	onOpenEditor: (nodeId: string, target: ViewEditorTarget) => void;
	/** The notes' actions, as on the flow canvas; null while the graph can't be edited. */
	comments: ViewCommentActions | null;
	/** Jumps between methods, as on the flow canvas; null while the graph can't be edited. */
	joints: ViewJoints | null;
	/** Shows a step in a popover; false when the step has nothing to show, and its context menu opens instead. */
	onPeekStep: (node: WorkflowNodeModel) => boolean;
	/** Moves a step to a new place, from the list; null while the graph can't be edited. */
	onMoveStep: ((sourceId: string, target: DropTarget) => void) | null;
	versions: { connectionId: string | null; items: HistoryVersionItem[] };
	/** The minimized logs bar floats over the bottom edge, so bottom panels sit above it. */
	hasOverlaidLogsBar: boolean;
};

/**
 * Lays the chosen view over the flow canvas, which stays mounted underneath —
 * its viewport, selection and shortcuts survive a round trip through a view.
 */
export function WorkflowViewHost({ nodes, edges, fieldBindings, onNodesChange, onNodeDoubleClick,
	onOpenContextMenu, onOpenEditor, onPeekStep, onMoveStep, comments, joints, versions, hasOverlaidLogsBar }: WorkflowViewHostProps) {
	const mode = useWorkflowViewStore((state) => state.mode);
	const custom = useWorkflowViewStore((state) => state.custom);
	const setCustom = useWorkflowViewStore((state) => state.setCustom);
	const saved = useWorkflowViewStore((state) => state.saved);
	const saveCustom = useWorkflowViewStore((state) => state.saveCustom);
	const removeSaved = useWorkflowViewStore((state) => state.removeSaved);
	const testRun = useTestRun();
	const isEditLocked = !!testRun && testRun.phase !== 'idle' && !testRun.isPaused;
	const versionDiff = useVersionDiff({ connectionId: versions.connectionId, versions: versions.items,
		nodes, isActive: mode === 'versions' });

	const selectNode = useCallback((nodeId: string | null) => {
		onNodesChange(nodes.filter((node) => !!node.selected !== (node.id === nodeId))
			.map((node) => ({ id: node.id, type: 'select', selected: node.id === nodeId })));
	}, [nodes, onNodesChange]);

	if (mode === 'flow') return null;
	const overlayClass = `workflowViewOverlay${hasOverlaidLogsBar ? ' workflowViewOverlay--aboveLogs' : ''}`;

	if (mode === 'list') {
		return <div className={overlayClass}>
			<WorkflowStepList nodes={nodes} edges={edges} fieldBindings={fieldBindings} isEditLocked={isEditLocked}
				onSelectNode={selectNode} onOpenEditor={onOpenEditor} onNodeDoubleClick={onNodeDoubleClick}
				onOpenContextMenu={onOpenContextMenu} onMoveStep={onMoveStep} />
		</div>;
	}

	return <div className={overlayClass}>
		<WorkflowViewCanvas mode={mode} custom={custom} nodes={nodes} edges={edges} fieldBindings={fieldBindings}
			diff={mode === 'versions' ? versionDiff.diff : null} isEditLocked={isEditLocked}
			onSelectNode={selectNode} onNodeDoubleClick={onNodeDoubleClick} onOpenContextMenu={onOpenContextMenu}
			onOpenEditor={onOpenEditor} onPeekStep={mode === 'detail' ? onPeekStep : undefined} comments={comments} joints={joints}>
			{mode === 'custom' && <CustomViewPanel config={custom} saved={saved} onChange={setCustom}
				onSave={saveCustom} onRemoveSaved={removeSaved} />}
			{mode === 'versions' && <VersionComparePanel candidates={versionDiff.candidates}
				currentNumber={versionDiff.currentNumber}
				snapshotId={versionDiff.snapshotId} onSnapshotChange={versionDiff.setSnapshotId}
				diff={versionDiff.diff} isLoading={versionDiff.isLoading} hasFailed={versionDiff.hasFailed}
				nodes={nodes} onSelectNode={selectNode} />}
		</WorkflowViewCanvas>
	</div>;
}
