import { useState } from 'react';
import { hasComponentPermission } from '@/engine/policy';
import { useAuth } from '@features/auth/useAuth';
import { filterMenuSections, menuByType, type NodeMenuActionId } from '../context-menu/contextMenuData';
import type { NodeContextMenuProps } from './NodeContextMenu.types';
import { NodeContextMenuRow } from './NodeContextMenuRow';
import { NOTIFICATION_MENU_TARGETS } from '../../notification/model/notificationMenuTargets';

type Props = Pick<NodeContextMenuProps, 'menu' | 'node' | 'onClose' | 'onOpenRequestEditor'
  | 'onOpenConditionEditor' | 'onShowResponse' | 'onTryRequest' | 'onOpenAggregatorEditor' | 'onOpenConnectorEditor' | 'onOpenGlobalWritesEditor'
  | 'onCopyNodes' | 'onPasteNodes' | 'canPasteNodes' | 'onOpenNotificationEditor'
  | 'onDuplicateNode' | 'onDeleteNode' | 'onAddComment' | 'canEditGraph'> & {
  onEditLabel: () => void;
};

export function NodeContextMenuSections({ menu, node, onClose, onEditLabel,
  onOpenRequestEditor, onOpenConditionEditor, onShowResponse, onTryRequest, onOpenAggregatorEditor, onOpenConnectorEditor, onOpenGlobalWritesEditor,
  onCopyNodes, onPasteNodes, canPasteNodes, onOpenNotificationEditor, onDuplicateNode, onDeleteNode,
  onAddComment, canEditGraph }: Props) {
  const { normalizedUser } = useAuth();
  const [expandedRowId, setExpandedRowId] = useState<string | null>(null);
  if (!menu) return null;
  // The image is the connector's, not the step's — editing it needs connector rights.
  const canUpdateConnector = hasComponentPermission(normalizedUser?.permissions ?? [], 'CONNECTOR', 'UPDATE');
  // A step with a note shows and hides it from its own badge, so "add" is offered only without one.
  const canComment = !!onAddComment && !node?.data.anchoredComment;
  const sections = filterMenuSections(menuByType[menu.kind] || [], (id) => {
    if (id === 'change-connector-image') return canUpdateConnector;
    if (id === 'comment') return canComment;
    return true;
  });

  const run = (id: NodeMenuActionId) => {
    switch (id) {
      case 'change-label': return onEditLabel();
      case 'open-config':
        if (node?.type === 'if' || node?.type === 'loop') onOpenConditionEditor(menu.nodeId);
        break;
      case 'edit-url': onOpenRequestEditor(menu.nodeId, 'url'); break;
      case 'edit-headers': onOpenRequestEditor(menu.nodeId, 'header'); break;
      case 'edit-body': onOpenRequestEditor(menu.nodeId, 'body'); break;
      case 'show-response': onShowResponse(menu.nodeId); break;
      case 'try-request': onTryRequest(menu.nodeId); break;
      case 'configure-aggregator': onOpenAggregatorEditor(menu.nodeId); break;
      case 'write-globals': onOpenGlobalWritesEditor(menu.nodeId); break;
      case 'change-connector': onOpenConnectorEditor(menu.nodeId, 'switch'); break;
      case 'change-connector-image': onOpenConnectorEditor(menu.nodeId, 'image'); break;
      case 'copy': onCopyNodes(menu.nodeId); break;
      case 'paste': onPasteNodes(menu.nodeId); break;
      case 'duplicate': onDuplicateNode(menu.nodeId); break;
      case 'comment': onAddComment?.(menu.nodeId); break;
      case 'delete': onDeleteNode(menu.nodeId); break;
      case 'notification-open':
      case 'notification-tool':
      case 'notification-webhook':
      case 'notification-message':
      case 'notification-request-url':
      case 'notification-request-headers':
      case 'notification-request-body':
      case 'notification-response':
      case 'notification-rename':
        onOpenNotificationEditor(menu.nodeId, NOTIFICATION_MENU_TARGETS[id]); break;
      default: {
        const _exhaustive: never = id;
        return _exhaustive;
      }
    }
    onClose();
  };

  return <div className="contextMenuSections">{sections.map((section) =>
    <div key={section.id} className="contextMenuSection">
      {section.rows.map((row) => {
        const rowId = row.kind === 'action' ? row.action.id : row.id;
        return <NodeContextMenuRow key={rowId} row={row} isExpanded={expandedRowId === rowId} onRun={run}
          isDisabled={(id) => (id === 'paste' && !canPasteNodes)
            || ((id === 'duplicate' || id === 'delete') && !canEditGraph)}
          onToggle={() => setExpandedRowId((current) => current === rowId ? null : rowId)} />;
      })}
    </div>)}</div>;
}
