import type { NodeProps } from '@xyflow/react';
import type { CommentWorkflowNode } from '../../types/workflow.types';
import { CommentNote } from './CommentNote';

export function CommentNode({ id, data, selected }: NodeProps<CommentWorkflowNode>) {
	const isPreviewNode = !!(data.dragGhost || data.dropPlaceholder);

	return <CommentNote id={id} text={data.comment?.text ?? ''} isSelected={!!selected}
		isResizable={!isPreviewNode} onChangeText={data.onChangeCommentText}
		// A drag preview is a picture of the note, not the note: nothing on it acts.
		onMinimize={isPreviewNode ? undefined : data.onToggleComment}
		onDelete={isPreviewNode ? undefined : data.onDeleteNode} />;
}
