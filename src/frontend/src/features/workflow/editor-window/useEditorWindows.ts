import { useEffect, useRef, type MouseEvent as ReactMouseEvent } from 'react';
import type { WorkflowNodeModel } from '../types/workflow.types';
import type { WorkflowConditionEditorState, WorkflowMethodConfig,
	WorkflowMethodEditorState } from '../types/request-config.types';
import { editorTargetsOf, type ViewEditorTarget } from '../views/model/viewEditorTargets';
import { useViewEditorOpener } from '../views/useViewEditorOpener';
import { selectWindowStyle, useWorkflowViewStore } from '../views/workflowViewStore';
import { useEditorWindowHostStore } from './editorWindowHostStore';

/** What a right-click shows of a step, the first one it has. */
const PEEK_TARGETS: ViewEditorTarget[] = ['body', 'condition'];

type Params = {
	nodes: WorkflowNodeModel[];
	methodEditor: WorkflowMethodEditorState | null;
	conditionEditor: WorkflowConditionEditorState | null;
	responseNodeId: string | null;
	setMethodEditor: (state: WorkflowMethodEditorState | null) => void;
	setConditionEditor: (state: WorkflowConditionEditorState | null) => void;
	onShowResponse: (nodeId: string) => void;
	onCloseResponse: () => void;
	onCommitMethodConfig: (nodeId: string, config: WorkflowMethodConfig) => void;
	setFieldBindings: (fieldBindings: unknown[]) => void;
	openNotificationEditor: (nodeId: string) => void;
	onNodeDoubleClick: (event: ReactMouseEvent, node: WorkflowNodeModel) => void;
};

/**
 * Page-side rules for editors that do not sit in a modal: the canvas stays
 * usable behind them, so picking another step moves the open editor to it, the
 * drawer pairs a request with its response, and every way of leaving an editor
 * keeps what was typed in it (see useMethodConfigDialogState's commitSession).
 */
export const useEditorWindows = ({ nodes, methodEditor, conditionEditor, responseNodeId, setMethodEditor, setConditionEditor,
	onShowResponse, onCloseResponse, onCommitMethodConfig, setFieldBindings, openNotificationEditor,
	onNodeDoubleClick }: Params) => {
	const windowStyle = useWorkflowViewStore(selectWindowStyle);
	const isDocked = windowStyle !== 'modal';
	const setTemporaryStyle = useWorkflowViewStore((state) => state.setTemporaryStyle);
	const openEditor = useViewEditorOpener({ setMethodEditor, setConditionEditor, onShowResponse, onCloseResponse,
		openNotificationEditor });

	// A temporary style lasts while its window is open; closing it returns to the chosen style.
	const isOpen = !!methodEditor || !!conditionEditor || !!responseNodeId;
	const wasOpenRef = useRef(isOpen);
	useEffect(() => {
		if (wasOpenRef.current && !isOpen) {
			setTemporaryStyle(null);
			// With every editor closed there is nothing left to lead back from.
			useEditorWindowHostStore.getState().setReturnTo(null);
		}
		wasOpenRef.current = isOpen;
	}, [isOpen, setTemporaryStyle]);

	const selected = nodes.filter((node) => node.selected);
	const selectedId = selected.length === 1 ? selected[0].id : null;
	const lastSelectedRef = useRef(selectedId);
	useEffect(() => {
		if (selectedId === lastSelectedRef.current) return;
		lastSelectedRef.current = selectedId;
		const node = nodes.find((item) => item.id === selectedId);
		// A popover closes when another step is clicked, as a context menu does; the other styles follow the selection.
		if (!isDocked || windowStyle === 'popover' || !node) return;
		const openFor = methodEditor?.nodeId ?? responseNodeId;
		const target: ViewEditorTarget | null = methodEditor?.mode ?? (responseNodeId ? 'response' : null);
		if (!target || openFor === node.id || !editorTargetsOf(node).includes(target)) return;
		openEditor(node.id, target);
	}, [isDocked, methodEditor, nodes, openEditor, responseNodeId, selectedId, windowStyle]);

	const editedNode = methodEditor ? nodes.find((node) => node.id === methodEditor.nodeId) : undefined;
	const drawerResponseNodeId = windowStyle === 'drawer' && !responseNodeId && editedNode
		&& editorTargetsOf(editedNode).includes('response') ? editedNode.id : null;

	return {
		isDocked,
		/** Switches the open window to another of its editors, keeping its style (a temporary one included). */
		openEditor,
		/** Opens an editor in the chosen style, ending any temporary one. */
		openInChosenStyle: (nodeId: string, target: ViewEditorTarget) => {
			setTemporaryStyle(null);
			openEditor(nodeId, target);
		},
		/** A right-click on a step: a request's body or an operator's condition in a popover at the card,
		 * whatever style is chosen. */
		peekStep: (node: WorkflowNodeModel) => {
			const target = PEEK_TARGETS.find((item) => editorTargetsOf(node).includes(item));
			if (!target) return false;
			if (responseNodeId) onCloseResponse();
			setTemporaryStyle('popover');
			openEditor(node.id, target);
			return true;
		},
		/** The response shown: the one asked for, or in the drawer the one beside the request. */
		shownResponseNodeId: responseNodeId ?? drawerResponseNodeId,
		isResponseAside: !!drawerResponseNodeId,
		onNodeDoubleClick: (event: ReactMouseEvent, node: WorkflowNodeModel) => {
			// Nothing stops a double-click behind a docked response, and it would stack a second editor on it.
			if (isDocked) onCloseResponse();
			setTemporaryStyle(null);
			onNodeDoubleClick(event, node);
		},
		commitMethodConfig: (nodeId: string, config: WorkflowMethodConfig, nextBindings?: unknown[]) => {
			if (Array.isArray(nextBindings)) setFieldBindings(nextBindings);
			onCommitMethodConfig(nodeId, config);
		},
	};
};
