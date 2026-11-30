import { useEffect, useState } from 'react';
import { message } from 'antd';
import { notifyError } from '@shared/ui/feedback/notifyError';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { useWorkflowValidation } from './useWorkflowValidation';
import { useSaveProblemsGate } from './useSaveProblemsGate';
import { useWorkflowIssues } from '../problems/useWorkflowIssues';
import { getIssueTone } from '../problems/workflowProblems';
import { useSaveWorkflow } from './useSaveWorkflow';
import { useAssignWorkflowCategory } from './useAssignWorkflowCategory';
import { useWorkflowTemplates } from './useWorkflowTemplates';
import { useWorkflowHistoryActions } from './useWorkflowHistoryActions';
import { useWorkflowCanvasActions } from './useWorkflowCanvasActions';
import { useWorkflowHeaderActions } from './useWorkflowHeaderActions';
import { useBuildTestPayload } from './useBuildTestPayload';
import { useDeleteSelectedNode } from './useDeleteSelectedNode';
import { useWorkflowUndoShortcuts } from './useWorkflowUndoShortcuts';
import { useCopySelectedNodeShortcut } from './useCopySelectedNodeShortcut';
import { usePasteCopiedNodeShortcut } from './usePasteCopiedNodeShortcut';
import { useDuplicateSelectedNodeShortcut } from './useDuplicateSelectedNodeShortcut';
import type { useWorkflowPageState } from './useWorkflowPageState';
import { createWorkflowClipboard, type WorkflowClipboard } from '../clipboard/workflowClipboard';
import { useWorkflowClipboard } from '../clipboard/useWorkflowClipboard';
import { usePasteClipboard } from '../clipboard/usePasteClipboard';
import { getSelectedDragGroup } from '../drag-drop/workflowDropTarget.utils';
import { createShortId } from '@shared/lib/createId';
import { buildConnectionPayload } from '../api/connectionPayload';

type Params = {
	connectionId?: string;
	readOnly: boolean;
	/** True while a test run is executing — synced up from inside TestRunProvider
	 * by TestRunEditLockSync. Locks every edit surface for its duration. */
	isTestRunLocked?: boolean;
	page: ReturnType<typeof useWorkflowPageState>;
};

export const useWorkflowActions = ({ connectionId, readOnly,
	isTestRunLocked = false, page }: Params) => {
	const { t } = useI18n('workflow');
	const isEditLocked = readOnly || isTestRunLocked;
	const { connection, workflow, connectors, invokers, view, changes } = page;
	const { headerState, fieldBindings, categoryId } = connection;
	const [isShortcutsOpen, setIsShortcutsOpen] = useState(false);
	const [schedulesOpen, setSchedulesOpen] = useState(false);
	const [changeHistoryOpen, setChangeHistoryOpen] = useState(false);
	const [problemsOpen, setProblemsOpen] = useState(false);
	const [focusedProblemNodeId, setFocusedProblemNodeId] = useState<string | null>(null);
	const issues = useWorkflowIssues(view.hydratedNodes, workflow.edges, fieldBindings);
	const [jsonEditorOpen, setJsonEditorOpen] = useState(false);
	const [jsonEditorValue, setJsonEditorValue] = useState<Record<string, unknown> | null>(null);
	const [unsavedId] = useState(() => createShortId('unsaved'));
	const clipboardWorkflowId = view.activeConnectionId ?? unsavedId;
	const clipboard = useWorkflowClipboard();
	const copiedNodeIds = clipboard.snapshot?.rootIds ?? [];
	const externalPaste = usePasteClipboard({nodes: workflow.nodes, edges: workflow.edges,
		fieldBindings, connectors, disabled: isEditLocked,
		onApply: workflow.onApplyPastedGraph});
	const copyNodes = (ids: string[]) => {
		try {
			const sourceNodes = view.hydratedNodes.map((node) => ({...node, data: {...node.data,
				connector: node.data.connector ? {...node.data.connector,
					invokerName: node.data.connector.invokerName ?? connectors.find((connector) =>
						connector.connectorId === node.data.connector?.connectorId)?.invoker?.name,
				} : undefined}}));
			const snapshot = createWorkflowClipboard(String(clipboardWorkflowId), ids, sourceNodes, workflow.edges, fieldBindings);
			clipboard.copy(snapshot);
			message.success(t('messages.nodeCopied', {count: snapshot.nodes.filter((node) => node.type !== 'comment').length}));
		} catch { notifyError(t('pasteCheck.copyFailed')); }
	};
	const [pasteOperatorTarget, setPasteOperatorTarget] = useState<{
		sourceNodeIds: string[];
		snapshot: WorkflowClipboard | null;
		targetNodeId: string;
	} | null>(null);
	const validation = useWorkflowValidation({ persistedTitle: connection.persistedTitle,
		nodes: view.hydratedNodes, edges: workflow.edges,
		setNodeError: workflow.onSetNodeError,
		centerOnNode: workflow.centerOnNode });
	const saveProblems = useSaveProblemsGate({ nodes: view.hydratedNodes, edges: workflow.edges,
		setNodeError: workflow.onSetNodeError, centerOnNode: workflow.centerOnNode });
	const saveWorkflow = useSaveWorkflow({ connectionId: view.activeConnectionId,
		categoryId, nodes: view.hydratedNodes, edges: workflow.edges, fieldBindings,
		getViewport: workflow.getViewport, clearNodeErrors: workflow.onClearNodeErrors,
		resolveError: validation.resolveAndHighlightError,
		validateEnhancementScripts: validation.validateEnhancementScripts,
		validateSaveProblems: saveProblems.validateSaveProblems,
		setFieldBindings: connection.setFieldBindings,
		setHeaderState: connection.setHeaderState,
		setPersistedTitle: connection.setPersistedTitle,
		setCategoryId: connection.setCategoryId,
		setBaselineSnapshot: changes.setBaselineSnapshot,
		setChangeSource: changes.setChangeSource,
		setHistoryPreviewSnapshot: changes.setHistoryPreviewSnapshot,
		setHistoryVersions: connection.setHistoryVersions,
		setSelectedHistoryVersionId: connection.setSelectedHistoryVersionId,
		setCreatedConnectionId: connection.setCreatedConnectionId,
	});
	// Runs before the save-comment dialog opens, so the user is not asked for a
	// comment on a save that is going to be refused.
	const confirmBeforeSave = async (): Promise<boolean> => {
		workflow.onClearNodeErrors();
		const blockingMessage = saveProblems.validateSaveProblems(fieldBindings);
		if (blockingMessage) {
			notifyError(blockingMessage);
			return false;
		}
		return saveProblems.confirmSaveWarnings(fieldBindings);
	};
	const category = useAssignWorkflowCategory({ title: headerState.title,
		description: headerState.description, saveWorkflow });
	const templates = useWorkflowTemplates({ connectionId: view.activeConnectionId,
		headerState, setHeaderState: connection.setHeaderState, nodes: view.hydratedNodes,
		edges: workflow.edges, fieldBindings,
		setFieldBindings: connection.setFieldBindings, connectors,
		getViewport: workflow.getViewport, setWorkflowGraph: workflow.setWorkflowGraph,
		markDirty: changes.markDirty });
	const history = useWorkflowHistoryActions({ connectionId: view.activeConnectionId,
		baselineSnapshot: changes.baselineSnapshot, connectors, invokers,
		setHistoryVersions: connection.setHistoryVersions,
		setSelectedId: connection.setSelectedHistoryVersionId,
		setHeaderState: connection.setHeaderState,
		setFieldBindings: connection.setFieldBindings,
		setHistoryPreviewSnapshot: changes.setHistoryPreviewSnapshot,
		setChangeSource: changes.setChangeSource,
		applyGraph: (state) => workflow.setWorkflowGraph(
			state.nodes, state.edges, state.viewport, { centerStart: true }),
		isTestRunLocked,
		closeEditors: () => {
			workflow.setSidebarAction(null);
			workflow.setContextMenu(null);
			workflow.setMethodEditor(null);
			workflow.setConditionEditor(null);
		},
	});
	const canvas = useWorkflowCanvasActions({ setSidebarAction: workflow.setSidebarAction,
		setContextMenu: workflow.setContextMenu, setHistoryOpen: workflow.setHistoryOpen,
		setMethodEditor: workflow.setMethodEditor,
		setConditionEditor: workflow.setConditionEditor,
		setNotificationEditor: workflow.setNotificationEditor,
		cancelJoint: workflow.onCancelJoint });
	const header = useWorkflowHeaderActions({
		openAssignCategory: () => category.setOpen(true),
		downloadTemplate: templates.downloadConnectionTemplate,
		openSaveTemplate: templates.openSaveTemplateDialog,
		openLoadTemplate: templates.openLoadTemplateDialog,
		openJsonEditor: () => {
			const jsonValue: Record<string, unknown> = buildConnectionPayload({
				connectionId: view.activeConnectionId,
				title: headerState.title,
				description: headerState.description,
				nodes: view.hydratedNodes,
				edges: workflow.edges,
				viewport: workflow.getViewport(),
				fieldBindings,
				categoryId,
			});
			delete jsonValue.name;
			setJsonEditorValue(jsonValue);
			setJsonEditorOpen(true);
		},
		openShortcuts: () => setIsShortcutsOpen(true),
		openHistory: () => workflow.setHistoryOpen(true),
		openChangeHistory: () => {
			setSchedulesOpen(false);
			workflow.setHistoryOpen(false);
			setProblemsOpen(false);
			canvas.closeCanvasPanels();
			setChangeHistoryOpen(true);
		},
		closeChangeHistory: () => setChangeHistoryOpen(false),
		closeSchedules: () => setSchedulesOpen(false),
		closeCanvasPanels: canvas.closeCanvasPanels,
		refreshHistory: history.refreshVersions,
	});
	const buildTestPayload = useBuildTestPayload({ connectionId,
		title: headerState.title, description: headerState.description,
		nodes: view.hydratedNodes, edges: workflow.edges, fieldBindings,
		getViewport: workflow.getViewport, clearNodeErrors: workflow.onClearNodeErrors,
		validateEnhancementScripts: validation.validateEnhancementScripts,
		validateTestRunProblems: saveProblems.validateTestRunProblems });

	// Anything hosting its own editing surface: canvas-level keyboard shortcuts
	// must not reach past it into the graph underneath.
	const isEditorDialogOpen = !!(workflow.methodEditor || workflow.conditionEditor ||
		workflow.aggregatorEditor || workflow.globalWritesEditor || workflow.connectorEditor || workflow.notificationEditor || workflow.historyOpen || templates.templateDialogOpen ||
		templates.loadTemplateDialogOpen || templates.connectorMappingDialogOpen ||
		isShortcutsOpen || jsonEditorOpen || pasteOperatorTarget || externalPaste.checking);

	useDeleteSelectedNode({ readOnly: isEditLocked, nodes: workflow.nodes,
		onDeleteNodes: workflow.onDeleteNodes, disabled: isEditorDialogOpen });
	useWorkflowUndoShortcuts({ readOnly: isEditLocked, undo: workflow.undo,
		redo: workflow.redo,
		disabled: isEditorDialogOpen || !!workflow.responseNodeId });
	useCopySelectedNodeShortcut({
		disabled: isEditorDialogOpen || !!workflow.responseNodeId,
		nodes: workflow.nodes,
		edges: workflow.edges,
		onCopyNodes: copyNodes,
	});
	const pasteNodes = async (sourceNodeIds: string[], targetNodeId: string,
		direction: 'right' | 'bottom', copied = clipboard.snapshot) => {
		if (isEditLocked || externalPaste.checking || !copied) return;
		const sameWorkflow = copied.sourceWorkflowId === String(clipboardWorkflowId);
		// Same workflow with the originals still on the canvas: paste the live
		// steps exactly as before; the stored copy only fills in once they are gone.
		const originalsPresent = sourceNodeIds.every((id) => workflow.nodes.some((node) => node.id === id));
		const pasted = !sameWorkflow
			? await externalPaste.paste(copied, targetNodeId, direction)
			: await workflow.onPasteNodes(sourceNodeIds, targetNodeId, direction,
				originalsPresent ? undefined : copied);
		if (pasted) message.success(t('messages.nodePasted'));
	};
	usePasteCopiedNodeShortcut({
		disabled: isEditLocked || isEditorDialogOpen || !!workflow.responseNodeId,
		copiedNodeIds,
		nodes: workflow.nodes,
		onPasteNodes: (sourceNodeIds, targetNodeId) => {
			void pasteNodes(sourceNodeIds, targetNodeId, 'right');
		},
		onChooseOperatorPlacement: (sourceNodeIds, targetNodeId) =>
			setPasteOperatorTarget({ sourceNodeIds, targetNodeId, snapshot: clipboard.snapshot }),
	});
	const duplicateNode = async (nodeId: string) => {
		const duplicated = await workflow.onPasteNode(nodeId, nodeId, 'right');
		if (duplicated) message.success(t('messages.nodeDuplicated'));
	};
	useDuplicateSelectedNodeShortcut({
		disabled: isEditLocked || isEditorDialogOpen || !!workflow.responseNodeId,
		nodes: workflow.nodes,
		onDuplicateNode: (nodeId) => void duplicateNode(nodeId),
	});

	// When a run starts, close the non-modal edit surfaces that may already be
	// open — the sidebar could still add a step and the history panel could still
	// swap the whole graph out from under the executing run.
	const { setSidebarAction, setContextMenu, setHistoryOpen } = workflow;
	useEffect(() => {
		if (!isTestRunLocked) return;
		setSidebarAction(null);
		setContextMenu(null);
		setHistoryOpen(false);
		setChangeHistoryOpen(false);
	}, [isTestRunLocked, setSidebarAction, setContextMenu, setHistoryOpen]);

	// Looked up live, so the ring goes once the step's problems are fixed.
	const focusedIssue = [...issues.errors, ...issues.warnings, ...issues.notices]
		.find((issue) => issue.nodeId === focusedProblemNodeId);
	const problems = { issues, open: problemsOpen,
		focus: { nodeId: focusedProblemNodeId, tone: focusedIssue ? getIssueTone(focusedIssue) : null },
		setFocus: setFocusedProblemNodeId,
		focusNode: (nodeId: string) => {
			setFocusedProblemNodeId(nodeId);
			workflow.centerOnNode(nodeId);
		},
		clearFocus: () => setFocusedProblemNodeId(null),
		openPanel: () => {
			setSchedulesOpen(false);
			setChangeHistoryOpen(false);
			canvas.closeCanvasPanels();
			setProblemsOpen(true);
		},
		closePanel: () => setProblemsOpen(false) };

	return { validation, saveWorkflow, confirmBeforeSave, problems, category, templates, history, canvas, header,
		buildTestPayload, isShortcutsOpen, setIsShortcutsOpen,
		jsonEditorOpen, setJsonEditorOpen, jsonEditorValue,
		schedulesOpen, setSchedulesOpen, changeHistoryOpen, setChangeHistoryOpen,
		copiedNodeIds, pasteOperatorTarget,
		duplicateNodeFromMenu: (id: string) => {
			if (!isEditLocked && !isEditorDialogOpen) void duplicateNode(id);
		},
		copyNodeFromMenu: (id: string) => {
			if (isEditorDialogOpen) return;
			copyNodes(workflow.nodes.some((node) => node.id === id && node.selected)
				? getSelectedDragGroup(workflow.nodes, workflow.edges).rootIds : [id]);
		},
		canPasteNodes: copiedNodeIds.length > 0 && !isEditLocked && !isEditorDialogOpen,
		pasteAtNode: (targetNodeId: string) => {
			if (isEditLocked || isEditorDialogOpen || !clipboard.snapshot) return;
			const target = workflow.nodes.find((node) => node.id === targetNodeId);
			if (target?.type === 'if' || target?.type === 'loop') setPasteOperatorTarget({sourceNodeIds: copiedNodeIds, targetNodeId, snapshot: clipboard.snapshot});
			else void pasteNodes(copiedNodeIds, targetNodeId, 'right');
		},
		cancelPasteOperator: () => setPasteOperatorTarget(null),
		pasteOperatorInScope: () => {
			if (pasteOperatorTarget) void pasteNodes(pasteOperatorTarget.sourceNodeIds,
				pasteOperatorTarget.targetNodeId, 'bottom', pasteOperatorTarget.snapshot);
			setPasteOperatorTarget(null);
		},
		pasteOperatorAfter: () => {
			if (pasteOperatorTarget) void pasteNodes(pasteOperatorTarget.sourceNodeIds,
				pasteOperatorTarget.targetNodeId, 'right', pasteOperatorTarget.snapshot);
			setPasteOperatorTarget(null);
		} };
};
