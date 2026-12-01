import { createShortId } from '@shared/lib/createId';
import type { CommentWorkflowNode, WorkflowNodeModel } from '../types/workflow.types';
import { COMMENT_NODE_SIZE } from './graph.constants';
import { resolveCommentPosition } from './commentAnchor';

/** Used when the anchor hasn't been measured yet: the size of a step's icon. */
const NODE_BOX_SIZE = 96;
/** The selected step's toolbar starts this far above the step (`.nodeToolbar { top: -44px }`). */
const TOOLBAR_CLEARANCE = 44;
/** Between the note's bottom edge and the toolbar's top edge. */
const TOOLBAR_GAP = 8;

/** Creates the note for `anchorNodeId`, centred directly above that step's
 * toolbar, and from then on keeps that offset (the note follows its anchor —
 * see WorkflowCommentData.offset). It is placed there even when another node
 * is in the way: the note belongs to its step, and the user can drag it.
 * Returns undefined if the anchor is gone, since a note without one cannot exist. */
export const createCommentNode = (
  nodes: WorkflowNodeModel[],
  anchorNodeId: string,
): CommentWorkflowNode | undefined => {
  const anchor = nodes.find((node) => node.id === anchorNodeId);
  if (!anchor) return undefined;

  const anchorWidth = anchor.measured?.width ?? anchor.width ?? NODE_BOX_SIZE;
  const offset = {
    x: (anchorWidth - COMMENT_NODE_SIZE.width) / 2,
    y: -(COMMENT_NODE_SIZE.height + TOOLBAR_CLEARANCE + TOOLBAR_GAP),
  };

  return {
    id: createShortId('comment'),
    type: 'comment',
    position: resolveCommentPosition({ text: '', anchorNodeId, offset }, anchor.position),
    width: COMMENT_NODE_SIZE.width,
    height: COMMENT_NODE_SIZE.height,
    data: { title: '', kind: 'comment', comment: { text: '', anchorNodeId, offset } },
  };
};
