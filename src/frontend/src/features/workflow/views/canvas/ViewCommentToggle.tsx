import { useContext } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { ViewStepComment } from '../model/viewSteps';
import { ViewStepActionsContext } from './ViewStepActionsContext';

/** The card's comment badge: shows or hides the step's note, primary while the note is open. */
export function ViewCommentToggle({ comment }: { comment: ViewStepComment }) {
	const { t } = useI18n('workflow');
	const onToggle = useContext(ViewStepActionsContext)?.comments?.onToggle;
	const label = t(comment.isCollapsed ? 'comment.toggle.show' : 'comment.toggle.hide');
	// Keeps the press from selecting or opening the step under it.
	return <span className='workflowViewCommentToggle nodrag nopan' onClick={(event) => event.stopPropagation()}
		onDoubleClick={(event) => event.stopPropagation()}>
		<Tooltip content={label}>
			<IconButton type='text' size='xs' disabled={!onToggle} ariaLabel={label}
				iconProps={{ name: 'comment', size: 14, color: comment.isCollapsed ? 'default' : 'primary',
					isSubtle: comment.isCollapsed }}
				testId={`workflow-view-comment-toggle-${comment.nodeId}`} onClick={() => onToggle?.(comment.nodeId)} />
		</Tooltip>
	</span>;
}
