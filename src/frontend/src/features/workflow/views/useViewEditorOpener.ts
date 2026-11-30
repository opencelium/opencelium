import { useCallback } from 'react';
import type { WorkflowConditionEditorState, WorkflowMethodEditorState } from '../types/request-config.types';
import type { ViewEditorTarget } from './model/viewEditorTargets';

type Args = {
	setMethodEditor: (state: WorkflowMethodEditorState | null) => void;
	setConditionEditor: (state: WorkflowConditionEditorState | null) => void;
	onShowResponse: (nodeId: string) => void;
	openNotificationEditor: (nodeId: string) => void;
};

/** Opens a step's editor from a view's own controls, the same way the context menu does. */
export const useViewEditorOpener = ({ setMethodEditor, setConditionEditor, onShowResponse,
	openNotificationEditor }: Args) =>
	useCallback((nodeId: string, target: ViewEditorTarget) => {
		switch (target) {
			case 'url':
			case 'header':
			case 'body':
				setConditionEditor(null);
				setMethodEditor({ nodeId, mode: target });
				return;
			case 'response':
				onShowResponse(nodeId);
				return;
			case 'condition':
				setMethodEditor(null);
				setConditionEditor({ nodeId });
				return;
			case 'notification':
				openNotificationEditor(nodeId);
				return;
			default: {
				const _exhaustive: never = target;
				return _exhaustive;
			}
		}
	}, [onShowResponse, openNotificationEditor, setConditionEditor, setMethodEditor]);
