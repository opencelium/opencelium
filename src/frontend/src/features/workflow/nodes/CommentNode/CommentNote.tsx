import type { ChangeEvent, MouseEvent } from 'react';
import { NodeResizer } from '@xyflow/react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import { DeleteIconButton } from '@shared/ui/actions/DeleteIconButton';
import { COMMENT_NODE_MIN_SIZE } from '../../utils/graph.constants';

type Props = {
	id: string;
	text: string;
	isSelected: boolean;
	/** Shows the resize handles while selected. */
	isResizable: boolean;
	/** Absent while the note can't be edited; it renders read-only then. */
	onChangeText?: (nodeId: string, text: string) => void;
	onMinimize?: (nodeId: string) => void;
	onDelete?: (nodeId: string) => void;
};

/** A sticky note on a canvas: header with minimize and delete, then the text. */
export function CommentNote({ id, text, isSelected, isResizable, onChangeText, onMinimize, onDelete }: Props) {
	const { t } = useI18n('workflow');
	const onTextChange = (event: ChangeEvent<HTMLTextAreaElement>) => onChangeText?.(id, event.target.value);

	return (
		<div
			className='commentNodeWrap'
			// A comment has no configuration, so the node context menu (method /
			// operator actions) has nothing to offer for it.
			onContextMenu={(event: MouseEvent<HTMLDivElement>) => event.preventDefault()}
		>
			<NodeResizer
				isVisible={isSelected && isResizable && !!onChangeText}
				minWidth={COMMENT_NODE_MIN_SIZE.width}
				minHeight={COMMENT_NODE_MIN_SIZE.height}
				handleClassName='commentNodeResizeHandle'
				lineClassName='commentNodeResizeLine'
			/>
			<div className={`commentNode ${isSelected ? 'commentNodeSelected' : ''}`}>
				<div className='commentNodeHeader'>
					<Icon name='comment' size={12} isSubtle />
					<span>{t('comment.badge')}</span>
					{(onMinimize || onDelete) && (
						<span className='commentNodeActions nodrag nopan'>
							{onMinimize && <Tooltip content={t('comment.toggle.minimize')} placement='top'>
								<IconButton
									type='text'
									size='xs'
									iconProps={{ name: 'minimize', size: 12, isSubtle: true }}
									testId={`workflow-comment-minimize-${id}`}
									onClick={() => onMinimize(id)}
								/>
							</Tooltip>}
							{onDelete && <Tooltip content={t('comment.delete')} placement='top'>
								<DeleteIconButton iconSize={12} ariaLabel={t('comment.delete')}
									testId={`workflow-comment-delete-${id}`} onClick={() => onDelete(id)} />
							</Tooltip>}
						</span>
					)}
				</div>
				{/* The textarea owns the pointer inside the node: `nodrag` keeps
				    selecting text from turning into a node drag, `nowheel` keeps
				    scrolling a long note from zooming the canvas. */}
				<textarea
					className='commentNodeText nodrag nowheel'
					value={text}
					placeholder={t('comment.placeholder')}
					readOnly={!onChangeText}
					data-testid={`workflow-comment-text-${id}`}
					onChange={onTextChange}
				/>
			</div>
		</div>
	);
}
