import { useContext } from 'react';
import type { NodeProps } from '@xyflow/react';
import { CommentNote } from '../../nodes/CommentNode/CommentNote';
import type { ViewCommentNodeModel } from '../model/viewElements.types';
import { ViewStepActionsContext } from './ViewStepActionsContext';

/** A step's open note in the Detail view: the flow canvas' note, placed above the card. */
export function ViewCommentNode({ data, selected }: NodeProps<ViewCommentNodeModel>) {
	const comments = useContext(ViewStepActionsContext)?.comments ?? null;
	return <div className='workflowViewNote' data-testid={`workflow-view-comment-${data.anchorId}`}>
		<CommentNote id={data.commentNodeId} text={data.text} isSelected={!!selected}
			isResizable={false} onChangeText={comments?.onChangeText} onMinimize={comments?.onToggle}
			onDelete={comments?.onDelete} />
	</div>;
}
