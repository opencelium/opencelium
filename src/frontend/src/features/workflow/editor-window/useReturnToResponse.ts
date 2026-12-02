import { useEffect } from 'react';
import type { WorkflowNodeModel } from '../types/workflow.types';
import type { EditorWindowContextValue } from './EditorWindowContext';
import { useEditorWindowHostStore } from './editorWindowHostStore';

/**
 * The way back to the response an editor was opened from ("Used by" → Open):
 * a label and an action while another step is shown, nothing once that response
 * is shown again.
 */
export function useReturnToResponse(node: WorkflowNodeModel, isMainSlot: boolean,
	context: EditorWindowContextValue | null) {
	const returnTo = useEditorWindowHostStore((state) => state.returnTo);
	const setReturnTo = useEditorWindowHostStore((state) => state.setReturnTo);
	const setRestored = useEditorWindowHostStore((state) => state.setRestoredResponseField);
	const isBack = isMainSlot && returnTo?.nodeId === node.id;
	useEffect(() => {
		if (isBack) setReturnTo(null);
	}, [isBack, setReturnTo]);

	if (!isMainSlot || !returnTo || returnTo.nodeId === node.id || !context) return null;
	const origin = context.nodes.find((item) => item.id === returnTo.nodeId);
	if (!origin) return null;
	return {
		name: origin.data.subtitle || origin.data.title,
		run: () => {
			setRestored(returnTo);
			setReturnTo(null);
			context.openEditor(returnTo.nodeId, 'response');
		},
	};
}
