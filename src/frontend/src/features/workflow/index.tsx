import { listLocation } from '@shared/navigation/listLocation';
import { useLocation, useParams, useNavigate } from 'react-router-dom';
import { useMemo, useState } from 'react';
import { message } from 'antd';
import { WorkflowLoadError } from './components/WorkflowLoadError/WorkflowLoadError';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import './styles.css';
import { TemplateConnectorMappingDialog } from './components/template/TemplateConnectorMappingDialog/TemplateConnectorMappingDialog';
import { WorkflowPageHeader } from './components/WorkflowPageHeader/WorkflowPageHeader';
import { WorkflowNodeEditors } from './components/WorkflowNodeEditors/WorkflowNodeEditors';
import { WorkflowPanels } from './components/WorkflowPanels/WorkflowPanels';
import { WorkflowMain } from './components/WorkflowMain/WorkflowMain';
import { WorkflowPageDialogs } from './components/WorkflowPageDialogs/WorkflowPageDialogs';
import { TestRunProvider } from './test-run/TestRunProvider';
import { TestRunEditLockSync } from './test-run/TestRunEditLockSync';
import { useWorkflowPageState } from './hooks/useWorkflowPageState';
import { LogPlaygroundOpenContext } from '@features/logs';
import { useOpenExecutionPlayground } from './request-playground/hooks/useOpenExecutionPlayground';
import { useWorkflowActions } from './hooks/useWorkflowActions';
import { useDuplicatedWorkflowHint } from './hooks/useDuplicatedWorkflowHint';
import { buildLoopAncestorsByIndexPath } from './test-run/liveGraphStatus';
import { buildWorkflowIndexes } from './api/connectionPayload';
import { mapWorkflowJsonToWorkflowState } from './components/header/WorkflowJsonDialog/workflowJson.validate';
import { useSchedulesConnectionId } from './components/schedules/simulatedSchedulesConnection';
import { WorkflowProblemsBadge } from './problems/WorkflowProblemsBadge';
import { applyProblemFocus } from './problems/applyProblemFocus';
import { GlobalPickerScopeProvider } from '@entities/globalVariable/ui/picker/GlobalPickerScopeProvider';
import { workflowPickerScope } from '@entities/globalVariable/ui/picker/globalPicker';
import { useWorkflowRunPolicyNotice } from './components/run-policy/useWorkflowRunPolicyNotice';
import { useFocusElementFromUrl } from './hooks/useFocusElementFromUrl';
import { NotificationEditorContext } from './notification/ui/NotificationEditorContext';
import { useNotificationEditorOpener } from './notification/ui/useNotificationEditorOpener';
import { WorkflowViewSwitcher } from './views/switcher/WorkflowViewSwitcher';
import { EditorWindowStyleSelect } from './editor-window/EditorWindowStyleSelect';
import { EditorWindowContext } from './editor-window/EditorWindowContext';
import { useEditorWindows } from './editor-window/useEditorWindows';
import { WorkflowDesignProvider } from './design/WorkflowDesignProvider';

type WorkflowProps = {
  readOnly?: boolean;
};

export default function Workflow({ readOnly = false }: WorkflowProps = {}) {
  const navigate = useNavigate();
  const { state } = useLocation();
  const listSearch = state?.workflowListSearch;
  const openedFromList = typeof listSearch === 'string' && (listSearch === '' || listSearch.startsWith('?'));
  const returnUrl = openedFromList
    ? '/workflow' + listSearch
    : listLocation('/workflow');
  const { connectionId } = useParams<{ connectionId: string }>();
  const { t } = useI18n('workflow');
  useDuplicatedWorkflowHint();
  // Mirrored up from inside TestRunProvider by TestRunEditLockSync — see there
  // for why paused does not count as locked.
  const [isTestRunLocked, setIsTestRunLocked] = useState(false);
  const { connection, workflow, connectors, invokers, view, changes, derived,
    isLoading, retryLoad } = useWorkflowPageState({ connectionId, readOnly,
      leaveConfirmMessage: t('messages.unsavedLeaveConfirm') });
  const { headerState, setHeaderState, fieldBindings: loadedFieldBindings,
    setFieldBindings: setLoadedFieldBindings,
    selectedHistoryVersionId, setSelectedHistoryVersionId, categoryId, setCategoryId,
    isLoading: isConnectionLoading } = connection;
  const { hydratedNodes, activeConnectionId, displayedHistoryVersions, isSimulatedHistory } = view;
  // Not activeConnectionId: the tutorial teaches the schedules panel on an unsaved
  // graph, and only the pill and the panel may see its stand-in connection.
  const schedulesConnectionId = useSchedulesConnectionId(activeConnectionId);
  const { hasChanges: hasConnectionChanges,
    hasManualChanges: hasManualUnsavedChanges } = changes;
  const { selectedNode, contextMenuNode, editorNode, conditionNode, aggregatorNode,
    conditionConnection } = derived;
  const connectorEditorNode = hydratedNodes.find((node) => node.id === workflow.connectorEditor?.nodeId) ?? null;
  const loopAncestorsByIndexPath = useMemo(
    () => buildLoopAncestorsByIndexPath(hydratedNodes, workflow.edges),
    [hydratedNodes, workflow.edges],
  );
  // nodeId -> workflow tree-path index, for correlating a canvas node with its
  // live execution element (see ResponseDialog's paused live-response lookup).
  const nodeIndexById = useMemo(
    () => buildWorkflowIndexes(hydratedNodes, workflow.edges),
    [hydratedNodes, workflow.edges],
  );

  const selectAndCenterNode = (id: string) => {
    workflow.onNodesChange(workflow.nodes.filter((node) => !!node.selected !== (node.id === id))
      .map((node) => ({ id: node.id, type: 'select', selected: node.id === id })));
    workflow.centerOnNode(id);
  };
  const playground = useOpenExecutionPlayground({
    connectionId: activeConnectionId ?? undefined, readOnly, isLoading,
    nodes: hydratedNodes, indexById: nodeIndexById, selectNode: selectAndCenterNode,
  });
  useFocusElementFromUrl({ isLoading, nodes: hydratedNodes, edges: workflow.edges, selectNode: selectAndCenterNode });
  const playgroundNodeId = playground.dialog?.nodeId;
  const runPolicy = useWorkflowRunPolicyNotice({ connectionId: Number(activeConnectionId) || null,
    nodes: hydratedNodes, fieldBindings: loadedFieldBindings });
  const openNotificationEditor = useNotificationEditorOpener({ setNotificationEditor: workflow.setNotificationEditor,
    closeOtherEditors: workflow.closeNodeEditors });
  const isGraphLocked = readOnly || isTestRunLocked;
  const actions = useWorkflowActions({ connectionId, readOnly, isTestRunLocked,
    page: { connection, workflow, connectors, invokers, view, changes, derived,
      isLoading, retryLoad } });
  const { validation, saveWorkflow: handleSave, confirmBeforeSave, problems, category, templates: templateActions,
    history: historyActions, canvas, header, buildTestPayload, isShortcutsOpen,
    setIsShortcutsOpen, schedulesOpen, setSchedulesOpen, changeHistoryOpen,
    jsonEditorOpen, setJsonEditorOpen, jsonEditorValue,
    setChangeHistoryOpen, pasteOperatorTarget, cancelPasteOperator,
    pasteOperatorInScope, pasteOperatorAfter } = actions;
  const { validateTitle, resolveAndHighlightError: resolveAndHighlightWorkflowError } = validation;
  const { closeCanvasPanels, handleNodeDoubleClick } = canvas;
  const editorWindows = useEditorWindows({ nodes: hydratedNodes, methodEditor: workflow.methodEditor,
    conditionEditor: workflow.conditionEditor, responseNodeId: workflow.responseNodeId, setMethodEditor: workflow.setMethodEditor,
    setConditionEditor: workflow.setConditionEditor, onShowResponse: workflow.onShowResponse,
    onCloseResponse: workflow.onCloseResponse, onCommitMethodConfig: workflow.onCommitMethodConfig,
    setFieldBindings: setLoadedFieldBindings, openNotificationEditor, onNodeDoubleClick: handleNodeDoubleClick });
  const editorWindowContext = useMemo(() => ({ openEditor: editorWindows.openEditor, nodes: hydratedNodes,
    edges: workflow.edges, fieldBindings: loadedFieldBindings,
    commitMethodConfig: isGraphLocked ? undefined : editorWindows.commitMethodConfig }),
  [editorWindows.commitMethodConfig, editorWindows.openEditor, hydratedNodes, isGraphLocked, loadedFieldBindings,
    workflow.edges]);
  const viewCommentActions = useMemo(() => isGraphLocked ? null : {
    onAdd: workflow.onAddComment, onToggle: workflow.onToggleComment,
    onChangeText: workflow.onChangeCommentText, onDelete: workflow.onDeleteNode,
  }, [isGraphLocked, workflow.onAddComment, workflow.onChangeCommentText, workflow.onDeleteNode,
    workflow.onToggleComment]);
  const viewJoints = useMemo(() => isGraphLocked ? null : {
    sourceId: workflow.jointSourceId, verdicts: workflow.jointVerdicts, deadEndNodeId: workflow.jointDeadEndNodeId,
    onStart: workflow.onStartJoint, onConfirm: workflow.onConfirmJoint, onCancel: workflow.onCancelJoint,
    onRemove: workflow.onRemoveJoint,
  }, [isGraphLocked, workflow.jointDeadEndNodeId, workflow.jointSourceId, workflow.jointVerdicts,
    workflow.onCancelJoint, workflow.onConfirmJoint, workflow.onRemoveJoint, workflow.onStartJoint]);
  const canvasNodes = useMemo(() => applyProblemFocus(hydratedNodes, problems.focus.nodeId, problems.focus.tone),
    [hydratedNodes, problems.focus.nodeId, problems.focus.tone]);
  const { selectMenuItem: handleHeaderMenuSelect, showHistory: handleOpenHistory } = header;
  const { open: assignCategoryOpen, setOpen: setAssignCategoryOpen,
    isAssigning: isAssigningCategory, assignCategory: handleAssignCategory } = category;
  const { templateDialogOpen, templateName, setTemplateName, templateDescription,
    setTemplateDescription, templateNameError, setTemplateNameError,
    isSavingTemplate, isDownloadingTemplate, closeSaveTemplateDialog,
    saveConnectionAsTemplate, downloadConnectionTemplate, loadTemplateDialogOpen,
    templates, selectedTemplateId, setSelectedTemplateId, isLoadingTemplates,
    isUploadingTemplate, uploadTemplateInLoadDialog, closeLoadTemplateDialog, isApplyingTemplate,
    connectorMappingDialogOpen, connectorMappingGroups, applySelectedTemplate,
    handleConfirmConnectorMapping, handleCancelConnectorMapping } = templateActions;

  if (connection.loadFailed) return <WorkflowLoadError onRetry={retryLoad} onCancel={() => navigate(returnUrl)} />;

  return (
    <WorkflowDesignProvider>
    <GlobalPickerScopeProvider scope={workflowPickerScope(Number(activeConnectionId) || null, categoryId)}>
    <TestRunProvider connectionId={connectionId} connectionTitle={headerState.title}
      buildTestPayload={buildTestPayload}
      onResolveStartError={resolveAndHighlightWorkflowError}
      loopAncestorsByIndexPath={loopAncestorsByIndexPath}>
    <TestRunEditLockSync onLockChange={setIsTestRunLocked} />
    <div className="page" data-testid="workflow-page">
      <WorkflowPageHeader connectionId={schedulesConnectionId} schedulesOpen={schedulesOpen}
        runPolicy={runPolicy}
        viewSwitcher={<>
          <WorkflowViewSwitcher isLensOpen={workflow.bindingLens.open} onToggleLens={workflow.bindingLens.onToggle} />
          <EditorWindowStyleSelect />
        </>}
        onToggleSchedules={() => setSchedulesOpen((open) => {
          if (!open) {
            workflow.setHistoryOpen(false);
            setChangeHistoryOpen(false);
            problems.closePanel();
          }
          return !open;
        })}
        header={{ initialName: headerState.title,
          initialDescription: headerState.description, onChange: setHeaderState,
          onMenuItemSelect: handleHeaderMenuSelect,
          menuLoadingItemId: isDownloadingTemplate ? 'download-template' : null,
          validateTitle, onSave: handleSave, confirmBeforeSave,
          problemsSlot: <WorkflowProblemsBadge issues={problems.issues} onOpen={problems.openPanel} />,
          saveDisabled: isLoading || !hasConnectionChanges,
          onOpenHistory: handleOpenHistory,
          readOnly: readOnly || isTestRunLocked, testRunLocked: isTestRunLocked,
          loading: isConnectionLoading,
          hasSavedConnection: !!activeConnectionId }} />
      <TemplateConnectorMappingDialog open={connection.mappingGroups.length > 0}
        purpose="repair" groups={connection.mappingGroups} connectors={connectors} invokers={invokers}
        onConfirm={connection.confirmRepair} onCancel={() => navigate(returnUrl)} />
      <WorkflowPageDialogs
        templates={{
          save: { open: templateDialogOpen, name: templateName,
            description: templateDescription, nameError: templateNameError,
            loading: isSavingTemplate, onNameChange: setTemplateName,
            onDescriptionChange: setTemplateDescription,
            onClearNameError: () => setTemplateNameError(''),
            onClose: closeSaveTemplateDialog, onSave: saveConnectionAsTemplate },
          load: { open: loadTemplateDialogOpen, templates, selectedId: selectedTemplateId,
            loading: isLoadingTemplates, uploading: isUploadingTemplate,
            applying: isApplyingTemplate, onSelect: setSelectedTemplateId,
            onUpload: uploadTemplateInLoadDialog,
            onClose: () => closeLoadTemplateDialog(isApplyingTemplate),
            onLoad: applySelectedTemplate },
          mapping: { open: connectorMappingDialogOpen, groups: connectorMappingGroups,
            connectors, invokers, onConfirm: handleConfirmConnectorMapping,
            onCancel: handleCancelConnectorMapping },
        }}
        shortcuts={{ open: isShortcutsOpen, onClose: () => setIsShortcutsOpen(false) }}
		jsonEditor={{ open: jsonEditorOpen, readOnly: readOnly || isTestRunLocked,
          connectors,
          value: jsonEditorValue ?? {},
          onApply: (payload) => {
            const state = mapWorkflowJsonToWorkflowState(payload);
            workflow.setWorkflowGraph(state.nodes, state.edges, state.viewport, { centerStart: true });
            setLoadedFieldBindings(state.fieldBindings);
            setHeaderState({ title: state.title, description: state.description });
            setCategoryId(state.categoryId);
            changes.markDirty();
            setJsonEditorOpen(false);
            message.success(t('json.applied'));
          },
          onClose: () => setJsonEditorOpen(false) }}
        pasteOperator={{ open: !!pasteOperatorTarget, onCancel: cancelPasteOperator,
          onPasteInScope: pasteOperatorInScope, onPasteAfter: pasteOperatorAfter }}
        category={{ open: assignCategoryOpen, currentCategoryId: categoryId,
          loading: isAssigningCategory, onClose: () => setAssignCategoryOpen(false),
          onAssign: handleAssignCategory }} />
      <LogPlaygroundOpenContext.Provider value={playground.openFromLogs}>
      <NotificationEditorContext.Provider value={isGraphLocked ? null : openNotificationEditor}>
      <WorkflowMain loading={isLoading} canvas={{ nodes: canvasNodes,
        edges: workflow.edges, isAnyNodeDragging: workflow.isAnyNodeDragging,
        restoredViewport: workflow.restoredViewport,
        viewportRestoreVersion: workflow.viewportRestoreVersion,
        centerStartVersion: workflow.centerStartVersion,
        onInit: workflow.setReactFlowInstance, activeAction: workflow.sidebarAction,
        jointSourceId: workflow.jointSourceId, jointVerdicts: workflow.jointVerdicts,
        jointDeadEndNodeId: workflow.jointDeadEndNodeId,
        onConfirmJoint: workflow.onConfirmJoint, onCancelJoint: workflow.onCancelJoint,
        onAddJoint: workflow.onStartJoint,
        onRemoveJoint: workflow.onRemoveJoint,
        onNodesChange: workflow.onNodesChange, onEdgesChange: workflow.onEdgesChange,
        onConnect: workflow.onConnect, onNodeDragStart: workflow.onNodeDragStart,
        onNodeDrag: workflow.onNodeDrag, onNodeDragStop: workflow.onNodeDragStop,
        onOpenAddStep: workflow.onOpenAddStep, onOpenContextMenu: workflow.setContextMenu,
        onNodeDoubleClick: editorWindows.onNodeDoubleClick, onDeleteNode: workflow.onDeleteNode,
        onOpenAggregatorEditor: (nodeId) => workflow.setAggregatorEditor({ nodeId }),
        onChangeCommentText: workflow.onChangeCommentText,
        onToggleComment: workflow.onToggleComment,
        onAddComment: workflow.onAddComment,
        onClearNodeErrors: workflow.onClearNodeErrors,
        fieldBindings: loadedFieldBindings,
        bindingLens: workflow.bindingLens,
        onFocusProblemNode: problems.setFocus,
        onPaneClick: () => {
          closeCanvasPanels({ keepEditors: editorWindows.isDocked });
          problems.clearFocus();
        } }}
        views={{ onOpenEditor: editorWindows.openInChosenStyle, onPeekStep: editorWindows.peekStep,
          onMoveStep: isGraphLocked ? null : workflow.onMoveStep,
          comments: viewCommentActions, joints: viewJoints,
          versions: { connectionId: isSimulatedHistory ? null : activeConnectionId ?? null,
            items: displayedHistoryVersions } }} />
      </NotificationEditorContext.Provider>
      </LogPlaygroundOpenContext.Provider>
      <WorkflowPanels
        sidebar={{ action: isTestRunLocked ? null : workflow.sidebarAction, selectedNode,
          connectionId: activeConnectionId, onClose: () => workflow.setSidebarAction(null),
          onSelect: workflow.onAddStep }}
        schedules={{ open: schedulesOpen, connectionId: schedulesConnectionId,
          connectionTitle: headerState.title, onClose: () => setSchedulesOpen(false) }}
        history={{ open: workflow.historyOpen, items: displayedHistoryVersions,
          selectedId: selectedHistoryVersionId,
          onSelectedIdChange: setSelectedHistoryVersionId,
          // A sample version never loads, so warning that it would replace the
          // unsaved canvas would ask the user to confirm something that won't happen.
          hasUnsavedChanges: hasManualUnsavedChanges && !isSimulatedHistory,
          onClose: () => workflow.setHistoryOpen(false),
          onSelectVersion: historyActions.selectVersion,
          onSaveComment: historyActions.saveComment,
          onDeleteVersion: historyActions.deleteVersion,
          onDownloadTemplate: downloadConnectionTemplate }}
        problems={{ open: problems.open, issues: problems.issues, onClose: problems.closePanel,
          onSelectNode: problems.focusNode }}
        changeHistory={{ open: changeHistoryOpen, entries: workflow.undoEntries,
          onClose: () => setChangeHistoryOpen(false),
          onJumpTo: workflow.jumpToUndoEntry }}
        bindingTable={{ open: workflow.bindingLens.tableOpen,
          nodes: hydratedNodes, edges: workflow.edges, fieldBindings: loadedFieldBindings,
          selectedKey: workflow.bindingLens.view.selectedKey,
          isDetailOpen: !!workflow.bindingLens.view.selectedKey,
          onClose: workflow.bindingLens.onCloseTable,
          onSelectBinding: (binding) => {
            workflow.bindingLens.onSelectBinding(binding.key);
            // The row's own method on the canvas behind: focused so the lens draws
            // its arcs, and centred because a binding picked from a list is as
            // likely as not to belong to a method that is currently off screen.
            const consumerNodeId = binding.consumer.nodeId;
            if (consumerNodeId) {
              workflow.bindingLens.onPinNode(consumerNodeId);
              workflow.centerOnNode(consumerNodeId);
            }
          } }}
        bindingDrawer={{ selectedKey: workflow.bindingLens.view.selectedKey,
          nodes: hydratedNodes, edges: workflow.edges, fieldBindings: loadedFieldBindings,
          readOnly: readOnly || isTestRunLocked,
          onFieldBindingsChange: setLoadedFieldBindings,
          onClose: workflow.bindingLens.onClearSelection,
          onSelectBinding: workflow.bindingLens.onSelectBinding,
          onOpenMethodEditor: (nodeId, mode) => workflow.setMethodEditor({ nodeId, mode }) }}
        contextMenu={{ menu: workflow.contextMenu, node: contextMenuNode,
          onCopyNodes: actions.copyNodeFromMenu, onPasteNodes: actions.pasteAtNode,
          canPasteNodes: actions.canPasteNodes,
          onChangeLabel: workflow.onChangeNodeLabel,
          onOpenRequestEditor: (nodeId, mode) => workflow.setMethodEditor({ nodeId, mode }),
          onOpenConditionEditor: (nodeId) => workflow.setConditionEditor({ nodeId }),
          onShowResponse: workflow.onShowResponse,
          onTryRequest: playground.open,
          onOpenAggregatorEditor: (nodeId) => workflow.setAggregatorEditor({ nodeId }),
          onOpenGlobalWritesEditor: (nodeId) => workflow.setGlobalWritesEditor({ nodeId }),
          onOpenConnectorEditor: (nodeId, kind) => workflow.setConnectorEditor({ nodeId, kind }),
          onOpenNotificationEditor: openNotificationEditor,
          onDuplicateNode: actions.duplicateNodeFromMenu,
          onDeleteNode: workflow.onDeleteNode,
          onAddComment: isGraphLocked ? undefined : workflow.onAddComment,
          canEditGraph: !isGraphLocked,
          onClose: () => workflow.setContextMenu(null) }} />
      <EditorWindowContext.Provider value={editorWindowContext}>
      <WorkflowNodeEditors
        response={{ open: !!editorWindows.shownResponseNodeId,
          node: hydratedNodes.find((node) => node.id === editorWindows.shownResponseNodeId) ?? null,
          nodeIndexById, loopAncestorsByIndexPath, isAside: editorWindows.isResponseAside,
          onClose: workflow.onCloseResponse }}
        method={{ open: !!workflow.methodEditor, node: editorNode,
          mode: workflow.methodEditor?.mode ?? null, nodes: hydratedNodes,
          edges: workflow.edges, fieldBindings: loadedFieldBindings,
          onFieldBindingsChange: setLoadedFieldBindings,
          onClose: () => workflow.setMethodEditor(null),
          onSave: (nodeId, config, nextBindings) => {
            if (Array.isArray(nextBindings)) setLoadedFieldBindings(nextBindings);
            workflow.onSaveMethodConfig(nodeId, config);
          },
          onCommit: editorWindows.commitMethodConfig }}
        condition={{ open: !!workflow.conditionEditor, node: conditionNode,
          nodes: hydratedNodes, edges: workflow.edges, connection: conditionConnection,
          onClose: () => workflow.setConditionEditor(null),
          onSave: workflow.onSaveConditionConfig }}
        globalWrites={{ open: !!workflow.globalWritesEditor,
          node: hydratedNodes.find((node) => node.id === workflow.globalWritesEditor?.nodeId) ?? null,
          nodes: hydratedNodes, edges: workflow.edges, connection: conditionConnection,
          isReadOnly: readOnly || isTestRunLocked,
          onClose: () => workflow.setGlobalWritesEditor(null),
          onSave: workflow.onSaveGlobalWrites }}
        aggregator={{ open: !!workflow.aggregatorEditor, node: aggregatorNode,
          onClose: () => workflow.setAggregatorEditor(null),
          onSave: workflow.onSaveDataAggregator }}
        connector={{ open: workflow.connectorEditor?.kind === 'switch', connectors,
          node: connectorEditorNode, onClose: () => workflow.setConnectorEditor(null),
          onChange: workflow.onChangeNodeConnector }}
        connectorImage={{ open: workflow.connectorEditor?.kind === 'image', connectors,
          node: connectorEditorNode, onClose: () => workflow.setConnectorEditor(null) }}
        requestPlayground={{ open: !!playgroundNodeId, execution: playground.dialog?.execution,
          node: hydratedNodes.find((node) => node.id === playgroundNodeId) ?? null,
          nodes: hydratedNodes, edges: workflow.edges, fieldBindings: loadedFieldBindings,
          connectionId: Number(activeConnectionId) || null,
          connectors, isReadOnly: readOnly || isTestRunLocked,
          onApplyConfig: workflow.onSaveMethodConfig,
          onClose: () => playground.open(null) }}
        notification={{ editor: workflow.notificationEditor, nodes: hydratedNodes, edges: workflow.edges,
          node: hydratedNodes.find((node) => node.id === workflow.notificationEditor?.nodeId) ?? null,
          fieldBindings: loadedFieldBindings, isReadOnly: isGraphLocked,
          onClose: () => workflow.setNotificationEditor(null),
          onSave: (nodeId, label, config, nextBindings) => {
            if (nextBindings) setLoadedFieldBindings(nextBindings);
            workflow.onSaveNotification(nodeId, label, config);
          } }} />
      </EditorWindowContext.Provider>
    </div>
    </TestRunProvider>
    </GlobalPickerScopeProvider>
    </WorkflowDesignProvider>
  );
}
