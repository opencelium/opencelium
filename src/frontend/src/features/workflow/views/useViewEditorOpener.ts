import { useCallback } from 'react';
import type { WorkflowConditionEditorState, WorkflowMethodEditorState } from '../types/request-config.types';
import type { ViewEditorTarget } from './model/viewEditorTargets';

type Args = {
	setMethodEditor: (state: WorkflowMethodEditorState | null) => void;
	setConditionEditor: (state: WorkflowConditionEditorState | null) => void;
	onShowResponse: (nodeId: string) => void;
	onCloseResponse: () => void;
	openNotificationEditor: (nodeId: string) => void;
};

/** Opens a step's editor from a view's own controls, the same way the context menu does. */
export const useViewEditorOpener = ({ setMethodEditor, setConditionEditor, onShowResponse, onCloseResponse,
	openNotificationEditor }: Args) =>
	useCallback((nodeId: string, target: ViewEditorTarget) => {
		switch (target) {
			case 'url':
			case 'header':
			case 'body':
				// A docked editor shows one at a time; an open method editor commits as it closes.
				setConditionEditor(null);
				onCloseResponse();
				setMethodEditor({ nodeId, mode: target });
				return;
			case 'response':
				setMethodEditor(null);
				setConditionEditor(null);
				onShowResponse(nodeId);
				return;
			case 'condition':
				setMethodEditor(null);
				onCloseResponse();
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
	}, [onCloseResponse, onShowResponse, openNotificationEditor, setConditionEditor, setMethodEditor]);
