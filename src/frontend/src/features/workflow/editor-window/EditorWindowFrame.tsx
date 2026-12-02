import { useEffect, useRef, type KeyboardEvent as ReactKeyboardEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import type { WorkflowNodeModel } from '../types/workflow.types';
import { editorTargetsOf, type ViewEditorTarget } from '../views/model/viewEditorTargets';
import { selectWindowStyle, useWorkflowViewStore } from '../views/workflowViewStore';
import { useEditorWindowContext } from './EditorWindowContext';
import { useEditorTabCounts } from './useEditorTabCounts';
import { useEditorWindowHostStore } from './editorWindowHostStore';
import { EditorWindowHead } from './EditorWindowHead';
import { useDismissOnOutsidePress } from './useDismissOnOutsidePress';
import { useReturnToResponse } from './useReturnToResponse';

type Props = {
	node: WorkflowNodeModel;
	activeTab: ViewEditorTarget | null;
	/** What is being edited, e.g. "Body" — shown under the step's name. */
	title: ReactNode;
	testId: string;
	/** 'aside' is the drawer's response half, which opens and closes with the request beside it. */
	slot?: 'main' | 'aside';
	onClose?: () => void;
	footer?: ReactNode;
	children: ReactNode;
};

/**
 * A step's editor docked on the page instead of in a modal: the same content,
 * framed with the step's name, a tab per editor the step has and the controls
 * to move between window styles. Renders into EditorWindowHost.
 */
const NO_NODES: WorkflowNodeModel[] = [];

export function EditorWindowFrame({ node, activeTab, title, testId, slot = 'main', onClose, footer, children }: Props) {
	const target = useEditorWindowHostStore((state) => slot === 'main' ? state.mainSlot : state.asideSlot);
	const setAnchorNodeId = useEditorWindowHostStore((state) => state.setAnchorNodeId);
	const windowStyle = useWorkflowViewStore(selectWindowStyle);
	const setTemporaryStyle = useWorkflowViewStore((state) => state.setTemporaryStyle);
	const enterFocus = useWorkflowViewStore((state) => state.enterFocus);
	const leaveFocus = useWorkflowViewStore((state) => state.leaveFocus);
	const context = useEditorWindowContext();
	const backAction = useReturnToResponse(node, slot === 'main', context);
	const tabCounts = useEditorTabCounts(node.id, context?.nodes ?? NO_NODES, context?.edges, context?.fieldBindings);
	// Notification steps have their own guided dialog, which stays a dialog.
	const tabs = editorTargetsOf(node).filter((tab) => tab !== 'notification'
		&& !(slot === 'main' && windowStyle === 'drawer' && tab === 'response' && activeTab !== 'response'));

	const frameRef = useRef<HTMLElement>(null);
	// A popover is a quick look at a step: like a context menu, a press elsewhere closes it.
	useDismissOnOutsidePress(frameRef, slot === 'main' && windowStyle === 'popover', onClose);

	useEffect(() => {
		if (slot !== 'main') return;
		setAnchorNodeId(node.id);
		return () => setAnchorNodeId(null);
	}, [node.id, setAnchorNodeId, slot]);

	if (!target) return null;
	const onKeyDown = (event: ReactKeyboardEvent) => {
		if (event.key === 'Escape' && onClose && !event.defaultPrevented) onClose();
	};
	const styleAction = slot !== 'main' ? null : windowStyle === 'popover'
		? { icon: 'panel-right' as const, labelKey: 'editorWindow.openInInspector', run: () => setTemporaryStyle('inspector') }
		: windowStyle === 'focus'
			? { icon: 'minimize' as const, labelKey: 'editorWindow.leaveFocus', run: leaveFocus }
			: { icon: 'maximize' as const, labelKey: 'editorWindow.enterFocus', run: enterFocus };

	return createPortal(<section ref={frameRef} className={`editorWindowFrame editorWindowFrame--${slot}`} data-testid={testId}
		aria-label={node.data.subtitle || node.data.title} onKeyDown={onKeyDown}>
		<EditorWindowHead node={node} title={title} tabs={slot === 'main' ? tabs : []} activeTab={activeTab}
			tabCounts={tabCounts} styleAction={styleAction} backAction={backAction} onClose={onClose}
			onSelectTab={context ? (tab) => context.openEditor(node.id, tab) : null} />
		<div className='editorWindowBody'>{children}</div>
		{footer && <footer className='editorWindowFoot'>{footer}</footer>}
	</section>, target);
}
