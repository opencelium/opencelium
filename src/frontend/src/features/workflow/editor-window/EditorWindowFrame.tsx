import { useEffect, type KeyboardEvent as ReactKeyboardEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Segmented } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { WorkflowNodeModel } from '../types/workflow.types';
import { ViewStepLogo } from '../views/canvas/ViewStepLogo';
import { editorTargetsOf, VIEW_EDITOR_TARGETS, type ViewEditorTarget } from '../views/model/viewEditorTargets';
import { useWorkflowViewStore } from '../views/workflowViewStore';
import { useOpenEditorFromWindow } from './EditorWindowContext';
import { useEditorWindowHostStore } from './editorWindowHostStore';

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
export function EditorWindowFrame({ node, activeTab, title, testId, slot = 'main', onClose, footer, children }: Props) {
	const { t } = useI18n('workflow');
	const target = useEditorWindowHostStore((state) => slot === 'main' ? state.mainSlot : state.asideSlot);
	const setAnchorNodeId = useEditorWindowHostStore((state) => state.setAnchorNodeId);
	const windowStyle = useWorkflowViewStore((state) => state.windowStyle);
	const setWindowStyle = useWorkflowViewStore((state) => state.setWindowStyle);
	const enterFocus = useWorkflowViewStore((state) => state.enterFocus);
	const leaveFocus = useWorkflowViewStore((state) => state.leaveFocus);
	const openEditor = useOpenEditorFromWindow();
	// Notification steps have their own guided dialog, which stays a dialog.
	const tabs = editorTargetsOf(node).filter((tab) => tab !== 'notification'
		&& !(slot === 'main' && windowStyle === 'drawer' && tab === 'response' && activeTab !== 'response'));

	useEffect(() => {
		if (slot !== 'main') return;
		setAnchorNodeId(node.id);
		return () => setAnchorNodeId(null);
	}, [node.id, setAnchorNodeId, slot]);

	if (!target) return null;
	const name = node.type === 'if' ? t('node.if') : node.type === 'loop' ? t('node.loop')
		: node.data.subtitle || node.data.title;
	const onKeyDown = (event: ReactKeyboardEvent) => {
		if (event.key === 'Escape' && onClose && !event.defaultPrevented) onClose();
	};
	const styleAction = windowStyle === 'popover'
		? { icon: 'expand' as const, label: 'editorWindow.openInInspector', run: () => setWindowStyle('inspector') }
		: windowStyle === 'focus'
			? { icon: 'minimize' as const, label: 'editorWindow.leaveFocus', run: leaveFocus }
			: { icon: 'maximize' as const, label: 'editorWindow.enterFocus', run: enterFocus };

	return createPortal(<section className={`editorWindowFrame editorWindowFrame--${slot}`} data-testid={testId}
		aria-label={name} onKeyDown={onKeyDown}>
		<header className='editorWindowHead'>
			<span className='workflowViewLogo editorWindowLogo'><ViewStepLogo node={node} size={15} /></span>
			<span className='editorWindowTitle'>
				<b title={name}>{name}</b>
				<small>{title}</small>
			</span>
			{slot === 'main' && <Tooltip content={t(styleAction.label)}>
				<IconButton type='text' size='xs' iconProps={{ name: styleAction.icon }} ariaLabel={t(styleAction.label)}
					testId='workflow-editor-window-style' onClick={styleAction.run} />
			</Tooltip>}
			{onClose && <Tooltip content={t('actions.close')}>
				<IconButton type='text' size='xs' iconProps={{ name: 'close' }} ariaLabel={t('actions.close')}
					testId='workflow-editor-window-close' onClick={onClose} />
			</Tooltip>}
		</header>
		{slot === 'main' && tabs.length > 1 && openEditor && activeTab && <div className='editorWindowTabs'>
			<Segmented<ViewEditorTarget> size='small' value={activeTab} data-testid='workflow-editor-window-tabs'
				onChange={(tab) => openEditor(node.id, tab)}
				options={tabs.map((tab) => ({ value: tab, label: t(VIEW_EDITOR_TARGETS[tab].labelKey) }))} />
		</div>}
		<div className='editorWindowBody'>{children}</div>
		{footer && <footer className='editorWindowFoot'>{footer}</footer>}
	</section>, target);
}
