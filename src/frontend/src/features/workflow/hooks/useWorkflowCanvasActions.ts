import type { Dispatch, SetStateAction } from 'react';
import type { NodeMouseHandler } from '@xyflow/react';
import type { WorkflowAction, WorkflowContextMenu,
	WorkflowNodeModel } from '../types/workflow.types';
import type { WorkflowConditionEditorState,
	WorkflowMethodEditorState } from '../types/request-config.types';
import type { NotificationEditorState } from '../notification/model/notification.types';

type Params = {
	setSidebarAction: Dispatch<SetStateAction<WorkflowAction | null>>;
	setContextMenu: Dispatch<SetStateAction<WorkflowContextMenu | null>>;
	setHistoryOpen: Dispatch<SetStateAction<boolean>>;
	setMethodEditor: Dispatch<SetStateAction<WorkflowMethodEditorState | null>>;
	setConditionEditor: Dispatch<SetStateAction<WorkflowConditionEditorState | null>>;
	setNotificationEditor: Dispatch<SetStateAction<NotificationEditorState | null>>;
	cancelJoint: () => void;
};

export const useWorkflowCanvasActions = ({ setSidebarAction, setContextMenu,
	setHistoryOpen, setMethodEditor, setConditionEditor, setNotificationEditor, cancelJoint }: Params) => {
	/** `keepEditors`: a pane click with a docked editor open must not throw away its unsaved condition. */
	const closeCanvasPanels = (options?: { keepEditors?: boolean }) => {
		setSidebarAction(null);
		setContextMenu(null);
		setHistoryOpen(false);
		if (!options?.keepEditors) setConditionEditor(null);
		cancelJoint();
	};

	const handleNodeDoubleClick: NodeMouseHandler<WorkflowNodeModel> = (_, node) => {
		setSidebarAction(null);
		setContextMenu(null);
		setHistoryOpen(false);
		if (node.type === 'notification') {
			setMethodEditor(null);
			setConditionEditor(null);
			setNotificationEditor({ nodeId: node.id, target: { kind: 'default' } });
			return;
		}
		if (node.type === 'connector' || node.type === 'system' ||
			node.type === 'trigger-connection') {
			setConditionEditor(null);
			setMethodEditor({ nodeId: node.id, mode: 'body' });
			return;
		}
		if (node.type === 'if' || node.type === 'loop') {
			setMethodEditor(null);
			setConditionEditor({ nodeId: node.id });
		}
	};

	return { closeCanvasPanels, handleNodeDoubleClick };
};
