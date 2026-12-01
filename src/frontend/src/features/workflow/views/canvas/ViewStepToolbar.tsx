import { useContext, type CSSProperties, type MouseEvent as ReactMouseEvent } from 'react';
import { useStore } from '@xyflow/react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { WorkflowNodeModel } from '../../types/workflow.types';
import { editorTargetsOf, VIEW_EDITOR_TARGETS } from '../model/viewEditorTargets';
import { ViewJumpButton } from './ViewJumpButton';
import { ViewStepActionsContext } from './ViewStepActionsContext';

/**
 * Over the selected step: one button per editor it has, and its context menu —
 * the step's actions without opening anything first.
 */
export function ViewStepToolbar({ node, hasComment }: { node: WorkflowNodeModel; hasComment: boolean }) {
	const { t } = useI18n('workflow');
	const actions = useContext(ViewStepActionsContext);
	const targets = editorTargetsOf(node);
	// Drawn at the flow toolbar's size whatever the view's zoom (fitting a view often zooms in).
	const zoom = useStore((state) => state.transform[2]);
	const style: CSSProperties = { transform: `translateX(-50%) scale(${1 / zoom})`, transformOrigin: 'bottom center' };
	if (!actions || node.type === 'start') return null;

	const openMenu = (event: ReactMouseEvent<HTMLElement>) => {
		const rect = event.currentTarget.getBoundingClientRect();
		actions.onOpenMenu(node, rect.left, rect.bottom + 4);
	};

	// Stops the press reaching the node, whose double-click would open the body as well.
	return <div className='nodeToolbar workflowViewToolbar nodrag nopan' data-testid={`workflow-view-toolbar-${node.id}`} style={style}
		onDoubleClick={(event) => event.stopPropagation()} onClick={(event) => event.stopPropagation()}>
		{targets.map((target) =>
			<Tooltip key={target} content={t(VIEW_EDITOR_TARGETS[target].labelKey)}>
				<IconButton type='text' size='xs' disabled={actions.isEditLocked}
					iconProps={{ name: VIEW_EDITOR_TARGETS[target].icon, size: 14 }}
					ariaLabel={t(VIEW_EDITOR_TARGETS[target].labelKey)}
					testId={`workflow-view-toolbar-${target}`}
					onClick={() => actions.onOpenEditor(node.id, target)} />
			</Tooltip>)}
		<ViewJumpButton node={node} />
		{!hasComment && actions.comments && <Tooltip content={t('comment.add')}>
			<IconButton type='text' size='xs' iconProps={{ name: 'comment', size: 14 }} ariaLabel={t('comment.add')}
				testId='workflow-view-toolbar-comment' onClick={() => actions.comments?.onAdd(node.id)} />
		</Tooltip>}
		{targets.length > 0 && <span className='nodeToolbarDivider' />}
		<Tooltip content={t('views.toolbar.more')}>
			<span onClick={openMenu} className='workflowViewToolbarMore'>
				<IconButton type='text' size='xs' iconProps={{ name: 'more', size: 14 }} ariaLabel={t('views.toolbar.more')}
					testId='workflow-view-toolbar-more' />
			</span>
		</Tooltip>
	</div>;
}
