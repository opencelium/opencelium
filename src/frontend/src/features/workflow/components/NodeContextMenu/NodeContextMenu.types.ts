import type { WorkflowContextMenu, WorkflowNodeModel } from '../../types/workflow.types';
import type { ConnectorEditorKind } from '../../types/request-config.types';
import type { OpenNotificationEditor } from '../../notification/ui/NotificationEditorContext';

export type NodeContextMenuProps = {
	menu: WorkflowContextMenu | null;
	node: WorkflowNodeModel | null;
	onClose: () => void;
	onCopyNodes: (nodeId: string) => void;
	onPasteNodes: (nodeId: string) => void;
	canPasteNodes: boolean;
	onChangeLabel: (nodeId: string, label: string) => void;
	onOpenRequestEditor: (nodeId: string, mode: 'url' | 'body' | 'header') => void;
	onOpenConditionEditor: (nodeId: string) => void;
	onShowResponse: (nodeId: string) => void;
	onTryRequest: (nodeId: string) => void;
	onOpenAggregatorEditor: (nodeId: string) => void;
	onOpenGlobalWritesEditor: (nodeId: string) => void;
	onOpenConnectorEditor: (nodeId: string, kind: ConnectorEditorKind) => void;
	onOpenNotificationEditor: OpenNotificationEditor;
	onDuplicateNode: (nodeId: string) => void;
	onDeleteNode: (nodeId: string) => void;
	/** Attaches a note; absent while the graph is locked (test run, read-only page). */
	onAddComment?: (nodeId: string) => void;
	/** False while the graph cannot be changed — duplicate and delete are then disabled. */
	canEditGraph: boolean;
};
