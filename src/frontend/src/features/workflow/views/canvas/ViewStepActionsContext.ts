import { createContext } from 'react';
import type { WorkflowNodeModel } from '../../types/workflow.types';
import type { JointTargetVerdict } from '../../utils/jumpValidator';
import type { ViewEditorTarget } from '../model/viewEditorTargets';

export type ViewStepActions = {
	isEditLocked: boolean;
	onOpenEditor: (nodeId: string, target: ViewEditorTarget) => void;
	/** Opens the step's context menu below the given point. */
	onOpenMenu: (node: WorkflowNodeModel, x: number, y: number) => void;
	/** The notes' actions, as on the flow canvas; absent while the graph can't be edited. */
	comments: ViewCommentActions | null;
	/** Jumps between methods, as on the flow canvas; absent while the graph can't be edited. */
	joints: ViewJoints | null;
};

export type ViewJoints = {
	/** The method a jump is being drawn from; the views highlight its possible targets meanwhile. */
	sourceId: string | null;
	verdicts: ReadonlyMap<string, JointTargetVerdict> | undefined;
	/** The selected method when no method can be its jump target; its Add button is disabled. */
	deadEndNodeId: string | null;
	onStart: (sourceNodeId: string) => void;
	onConfirm: (targetNodeId: string) => void;
	onCancel: () => void;
	onRemove: (sourceNodeId: string) => void;
};

export type ViewCommentActions = {
	/** Called with the step's id: its note does not exist yet. */
	onAdd: (anchorNodeId: string) => void;
	/** Minimizes or restores a note; called with the note's own id. */
	onToggle: (commentNodeId: string) => void;
	onChangeText: (commentNodeId: string, text: string) => void;
	onDelete: (commentNodeId: string) => void;
};

export const ViewStepActionsContext = createContext<ViewStepActions | null>(null);
