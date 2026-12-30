import { useCoreWorkflow } from '@entities/coreWorkflows/context';
import { Controls, Panel, ReactFlow, SelectionMode } from '@xyflow/react';
import type { EdgeChange, NodeChange, OnNodeDrag, ReactFlowInstance } from '@xyflow/react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { MouseEvent as ReactMouseEvent } from 'react';
import type {
  WorkflowEdgeModel,
  WorkflowNodeModel,
} from '../../types/workflow.types';
import type { LensEdgeModel, LensNodeModel, LensView } from '../../lens/bindingLens.types';
import type { LensActions } from '../../lens/buildLensElements';
import { isLensElementId } from '../../lens/lensIds';
import { useBindingGraph, useBindingLens } from '../../lens/useBindingLens';
import { buildNodeBindingSummaries, resolveFocusRelatedNodeIds } from '../../lens/bindingFocus';
import { BindingLensNodeProvider, type BindingLensNodeState } from '../../lens/BindingLensNodeContext';
import { BindingLensLegend } from '../../lens/BindingLensLegend';
import { BindingLensControls } from '../../lens/BindingLensControls';
import { useTestRun } from '../../test-run/useTestRun';
import type { WorkflowCanvasProps } from './WorkflowCanvas.types';
import { lensEdgeTypes, lensNodeTypes, workflowEdgeTypes, workflowNodeTypes } from './workflowCanvasTypes';
import { prepareWorkflowElements, type PrepareWorkflowCache } from './prepareWorkflowElements';
import { EMPTY_TEST_RUN_SCOPE, getTestRunScope } from './testRunScope.utils';
import { useEscapeKey } from './useEscapeKey';
import { JointDeadEndProvider } from './JointDeadEndContext';
import { JointPickingBar } from './JointPickingBar';
import { TestRunDebugControls } from './TestRunDebugControls';
import { WorkflowMinimap } from './minimap/WorkflowMinimap';
import { useBoxSelection } from './useBoxSelection';
import { useCtrlClickContextMenu } from './useCtrlClickContextMenu';
import { getDragSubtreeNodeIds } from '../../drag-drop/workflowDropTarget.utils';

// Where the graph's top-left-most point lands in the viewport on open —
// offset from the pane's top-left corner rather than dead center, clear of
// the top-left zoom Controls.
const GRAPH_VIEWPORT_OFFSET = { x: 200, y: 140 };

// Some workflows have nodes positioned above/left of the start node (e.g. a
// branch dragged upward), so anchoring on the start node alone can push that
// node off-screen above/left of the viewport. Anchor on the whole graph's
// bounding-box corner instead — `node.position` is already each node's own
// top-left corner, so the min across all nodes is the graph's top-left corner.
// The canvas renders the graph's own edges plus the derived binding-lens edges.
// Only this boundary knows about both; the graph state stays WorkflowEdgeModel.
type CanvasEdgeModel = WorkflowEdgeModel | LensEdgeModel;
type CanvasNodeModel = WorkflowNodeModel | LensNodeModel;
type CanvasInstance = ReactFlowInstance<CanvasNodeModel, CanvasEdgeModel>;

// Stable fallbacks: useBindingLens memoizes on these, so a fresh literal per
// render would rebuild the lens on every render of a canvas without one.
const NO_LENS_VIEW: LensView = { focusNodeId: null, expandedNodeIds: [], selectedKey: null };
const NO_LENS_ACTIONS: LensActions = {
  onExpandPair: () => {},
  onCollapseCard: () => {},
  onSelectBinding: () => {},
};

const positionGraphNearTopLeft = (
  instance: CanvasInstance | null,
  nodes: WorkflowNodeModel[],
  zoom: number,
) => {
  if (!instance || nodes.length === 0) return;

  const minX = Math.min(...nodes.map((node) => node.position.x));
  const minY = Math.min(...nodes.map((node) => node.position.y));

  requestAnimationFrame(() => {
    instance.setViewport(
      {
        x: GRAPH_VIEWPORT_OFFSET.x - minX * zoom,
        y: GRAPH_VIEWPORT_OFFSET.y - minY * zoom,
        zoom,
      },
      { duration: 0 },
    );
  });
};

export function WorkflowCanvas({
  nodes,
  edges,
  isAnyNodeDragging = false,
  activeAction,
  jointSourceId,
  jointVerdicts,
  jointDeadEndNodeId = null,
  onConfirmJoint,
  onCancelJoint,
  onAddJoint,
  onRemoveJoint,
  onNodesChange,
  onEdgesChange,
  onConnect,
  onNodeDragStart,
  onNodeDrag,
  onNodeDragStop,
  onOpenAddStep,
  onOpenContextMenu,
  onNodeDoubleClick,
  onDeleteNode,
  onOpenAggregatorEditor,
  onChangeCommentText,
  onToggleComment,
  onAddComment,
  onPaneClick,
  onFocusProblemNode,
  onClearNodeErrors,
  fieldBindings,
  bindingLens,
  hasOverlaidLogsBar = false,
  restoredViewport,
  viewportRestoreVersion = 0,
  centerStartVersion = 0,
  onInit,
  children,
}: WorkflowCanvasProps) {
  const reactFlowInstance = useRef<CanvasInstance | null>(null);
  const restoredViewportKey = restoredViewport
    ? `${viewportRestoreVersion}:${restoredViewport.x}:${restoredViewport.y}:${restoredViewport.zoom}`
    : undefined;
  const appliedViewportKey = useRef<string | undefined>(undefined);
  const centeredStartVersion = useRef<number>(0);
  const prepareCacheRef = useRef<PrepareWorkflowCache>({ nodes: new Map(), edges: new Map(), jointEdges: new Map() });

  // null outside a TestRunProvider (e.g. a canvas reused without the page wiring).
  const core = useCoreWorkflow();
  const testRun = useTestRun();
  // While a test run is actively RUNNING (starting/running/stopping, and not
  // paused) the graph must not be editable — the payload was already sent to
  // the backend, so any edit would silently diverge from what is actually
  // executing. Pausing the replay (see TestRunProvider.pauseAnimation) is
  // treated the same as idle here: the backend keeps executing in the
  // background regardless, but a paused debugging session is exactly when the
  // user wants to inspect/adjust the graph again — double-click still opens
  // MethodConfigDialog in a read-only mode for CONNECTOR/method nodes though
  // (see index.tsx), since persisting a config edit mid-execution would still
  // diverge from what the backend is actually running.
  const isEditLocked = !!testRun && testRun.phase !== 'idle' && !testRun.isPaused;
  const liveGraphStatus = testRun?.liveGraphStatus;
  // In live mode there is no "currently executing" token to show at all — no
  // dot, no node ring, no iteration counter, no branch label — only the
  // failure marking (if any) still renders. Passing a null step reuses
  // getTestRunScope's own "nothing is current" fallback, which already
  // returns exactly that (see its EMPTY_TEST_RUN_SCOPE-with-failures branch).
  const currentStep = testRun?.isLiveAnimation ? null : testRun?.currentStep ?? null;
  const testRunScope = useMemo(
    () => (liveGraphStatus ? getTestRunScope(nodes, edges, liveGraphStatus, currentStep) : EMPTY_TEST_RUN_SCOPE),
    [nodes, edges, liveGraphStatus, currentStep],
  );

  const callbacksRef = useRef({ onOpenAddStep, onOpenContextMenu, onDeleteNode, onOpenAggregatorEditor, onAddJoint, onRemoveJoint, onChangeCommentText, onToggleComment, onAddComment });
  callbacksRef.current = { onOpenAddStep, onOpenContextMenu, onDeleteNode, onOpenAggregatorEditor, onAddJoint, onRemoveJoint, onChangeCommentText, onToggleComment, onAddComment };
  const stableOnOpenAddStep = useCallback<NonNullable<typeof onOpenAddStep>>((...args) => callbacksRef.current.onOpenAddStep?.(...args), []);
  const stableOnOpenContextMenu = useCallback<NonNullable<typeof onOpenContextMenu>>((...args) => callbacksRef.current.onOpenContextMenu?.(...args), []);
  const stableOnDeleteNode = useCallback<NonNullable<typeof onDeleteNode>>((...args) => callbacksRef.current.onDeleteNode?.(...args), []);
  const stableOnOpenAggregatorEditor = useCallback<NonNullable<typeof onOpenAggregatorEditor>>((...args) => callbacksRef.current.onOpenAggregatorEditor?.(...args), []);
  const stableOnAddJoint = useCallback((nodeId: string) => callbacksRef.current.onAddJoint?.(nodeId), []);
  const stableOnRemoveJoint = useCallback((nodeId: string) => callbacksRef.current.onRemoveJoint?.(nodeId), []);
  const stableOnChangeCommentText = useCallback<NonNullable<typeof onChangeCommentText>>((...args) => callbacksRef.current.onChangeCommentText?.(...args), []);
  const stableOnToggleComment = useCallback<NonNullable<typeof onToggleComment>>((...args) => callbacksRef.current.onToggleComment?.(...args), []);
  const stableOnAddComment = useCallback<NonNullable<typeof onAddComment>>((...args) => callbacksRef.current.onAddComment?.(...args), []);

  // The failed node's red ring + pulse (testRunScope.utils.ts) otherwise stays
  // up for the rest of the run, but the user can dismiss it early with
  // Escape. Re-armed on the next failure (nonce bump) so a second failed run
  // shows its own highlight even if the first was dismissed.
  const [testRunFailureDismissed, setTestRunFailureDismissed] = useState(false);
  useEffect(() => {
    if (testRun?.errorRevealNonce) setTestRunFailureDismissed(false);
  }, [testRun?.errorRevealNonce]);
  const dismissTestRunFailure = useCallback(() => setTestRunFailureDismissed(true), []);
  useEscapeKey(true, dismissTestRunFailure);
  // Escape is also the joint picker's way out: clicking a node that cannot be
  // the target no longer cancels (it explains itself instead — see onNodeClick),
  // so this listener is mounted only for as long as a joint is being drawn.
  useEscapeKey(!!jointSourceId, onCancelJoint);
  // And it clears the red ring a rejected save or test run left on a node. That
  // ring otherwise stays until the next attempt, which is one attempt too long
  // once the user has read what it says.
  const hasNodeErrors = nodes.some((node) => node.data.hasError);
  useEscapeKey(hasNodeErrors, onClearNodeErrors);

  const { preparedEdges, preparedNodes } = prepareWorkflowElements({
    nodes,
    edges,
    activeAction,
    isAnyNodeDragging,
    onOpenAddStep: stableOnOpenAddStep,
    onOpenContextMenu: stableOnOpenContextMenu,
    onDeleteNode: stableOnDeleteNode,
    onOpenAggregatorEditor: stableOnOpenAggregatorEditor,
    jointSourceId,
    jointVerdicts,
    onAddJoint: core ? undefined : stableOnAddJoint,
    onRemoveJoint: stableOnRemoveJoint,
    onChangeCommentText: stableOnChangeCommentText,
    onToggleComment: stableOnToggleComment,
    onAddComment: stableOnAddComment,
    cache: prepareCacheRef.current,
    testRunScope,
    isEditLocked,
    testRunFailureDismissed,
  });

  const isLensOpen = !!bindingLens?.open;
  const bindingGraph = useBindingGraph({ nodes, edges, fieldBindings, open: isLensOpen });
  const lensView = bindingLens?.view ?? NO_LENS_VIEW;
  const lens = useBindingLens({
    graph: bindingGraph, nodes, view: lensView,
    actions: bindingLens?.actions ?? NO_LENS_ACTIONS,
  });
  // The badges and the dimming reach the nodes through context rather than node
  // data: a focus change then re-renders the nodes that read it instead of
  // rebuilding every node object (prepareWorkflowElements' cache stays intact),
  // and no lens state can leak into the graph the page saves.
  const onToggleLensFocus = bindingLens?.onToggleFocus;
  const lensNodeState = useMemo<BindingLensNodeState | null>(() => {
    if (!isLensOpen || !onToggleLensFocus) return null;
    return {
      summaryByNodeId: buildNodeBindingSummaries(bindingGraph),
      focusNodeId: lensView.focusNodeId,
      pinnedNodeId: bindingLens?.pinnedNodeId ?? null,
      relatedNodeIds: resolveFocusRelatedNodeIds(bindingGraph, lensView.focusNodeId),
      // The cards actually built, not merely the expanded ids: a node only stands
      // down for a card that is really there.
      cardNodeIds: new Set(lens.nodes.map((card) => card.data.anchorNodeId)),
      onToggleFocus: onToggleLensFocus,
    };
  }, [bindingGraph, bindingLens?.pinnedNodeId, isLensOpen, lens.nodes, lensView.focusNodeId,
    onToggleLensFocus]);
  // Hover previews a method's bindings; a node with none of its own clears the
  // preview rather than dimming the whole canvas to say so.
  const onHoverLensNode = bindingLens?.onHoverNode;
  // The lens's own cards are xyflow nodes, so the pointer entering one arrives
  // here as a node hover. Ignored on both edges: a card exists *because* of the
  // current focus, so touching the focus from it fed the derivation that produced
  // the card the pointer was already inside — which is what made it flicker.
  const handleNodeMouseEnter = useCallback((_: ReactMouseEvent, node: CanvasNodeModel) => {
    if (!onHoverLensNode || !lensNodeState || isLensElementId(node.id)) return;
    onHoverLensNode(lensNodeState.summaryByNodeId.has(node.id) ? node.id : null);
  }, [lensNodeState, onHoverLensNode]);
  const handleNodeMouseLeave = useCallback((_: ReactMouseEvent, node: CanvasNodeModel) => {
    if (isLensElementId(node.id)) return;
    onHoverLensNode?.(null);
  }, [onHoverLensNode]);
  const onFocusLensNode = bindingLens?.onFocusNode;
  const onClearLensFocus = bindingLens?.onClearFocus;
  // Selecting a method is the other way to ask what it is bound to, so it shows
  // the same card the badge does — while the lens is open, and only then. A
  // selected method with no bindings clears the focus rather than leaving another
  // method's card up: the selection is what the lens is describing.
  const handleNodeClick = useCallback((event: ReactMouseEvent, node: CanvasNodeModel) => {
    if (jointSourceId) {
      if (jointVerdicts?.get(node.id)?.valid) onConfirmJoint?.(node.id);
      return;
    }
    if (isLensElementId(node.id)) return;
    if ((event.metaKey || event.ctrlKey) && (node.type === 'if' || node.type === 'loop')) {
      const subtreeIds = getDragSubtreeNodeIds(node.id, nodes, edges);
      onNodesChange([...subtreeIds].map((id) => ({ id, type: 'select', selected: true })));
    }
    if (!isLensOpen) return;
    // The badge stops its own click here, so it keeps toggling rather than being
    // re-pinned by the selection it also makes.
    if (lensNodeState?.summaryByNodeId.has(node.id)) onFocusLensNode?.(node.id);
    else onClearLensFocus?.();
  }, [edges, isLensOpen, jointSourceId, jointVerdicts, lensNodeState, nodes,
    onClearLensFocus, onConfirmJoint, onFocusLensNode, onNodesChange]);
  const { onSelectionEnd } = useBoxSelection(edges, onNodesChange);
  const handlePaneClick = useCallback(() => {
    onClearLensFocus?.();
    onPaneClick?.();
  }, [onClearLensFocus, onPaneClick]);
  const canvasEdges = useMemo<CanvasEdgeModel[]>(
    () => lens.edges.length ? [...preparedEdges, ...lens.edges] : preparedEdges,
    [lens.edges, preparedEdges],
  );
  const canvasNodes = useMemo<CanvasNodeModel[]>(
    () => lens.nodes.length ? [...preparedNodes, ...lens.nodes] : preparedNodes,
    [lens.nodes, preparedNodes],
  );
  // Lens elements exist only for this render, so their changes (selection above
  // all) must never reach applyNode/EdgeChanges against the graph's own state.
  const handleEdgesChange = useCallback((changes: EdgeChange<CanvasEdgeModel>[]) => {
    const graphChanges = changes.filter((change) =>
      !isLensElementId('id' in change ? change.id : change.item.id));
    if (graphChanges.length) onEdgesChange(graphChanges as EdgeChange<WorkflowEdgeModel>[]);
  }, [onEdgesChange]);
  const handleNodesChange = useCallback((changes: NodeChange<CanvasNodeModel>[]) => {
    const graphChanges = changes.filter((change) =>
      !isLensElementId('id' in change ? change.id : change.item.id));
    if (graphChanges.length) onNodesChange(graphChanges as NodeChange<WorkflowNodeModel>[]);
  }, [onNodesChange]);
  const handleNodeContextMenu = useCtrlClickContextMenu(handleNodesChange, handleNodeClick);
  // A card is not selectable or draggable, but it is still double-clickable —
  // and double-click opens a method editor, which a card has no business doing.
  const handleNodeDoubleClick = onNodeDoubleClick && ((event: ReactMouseEvent,
    node: CanvasNodeModel) => {
    if (isLensElementId(node.id)) return;
    if (!core || !(node as WorkflowNodeModel).data.coreBranches) onNodeDoubleClick(event, node as WorkflowNodeModel);
  });

  useEffect(() => {
    if (!restoredViewport || !reactFlowInstance.current) return;
    if (appliedViewportKey.current === restoredViewportKey) return;
    appliedViewportKey.current = restoredViewportKey;
    requestAnimationFrame(() => {
      reactFlowInstance.current?.setViewport(restoredViewport, { duration: 0 });
    });
  }, [restoredViewport, restoredViewportKey]);

  useEffect(() => {
    if (!centerStartVersion || centeredStartVersion.current === centerStartVersion) return;
    if (!reactFlowInstance.current) return;
    centeredStartVersion.current = centerStartVersion;
    positionGraphNearTopLeft(reactFlowInstance.current, preparedNodes, restoredViewport?.zoom ?? 1);
  }, [centerStartVersion, preparedNodes, restoredViewport?.zoom]);

  // errorRevealNonce bumps once per failed run (after the same ~1.5s pause the
  // logs panel waits out before revealing the failing element — see
  // TestRunProvider). By then testRunScope.failedNodeIds already reflects the
  // failure, so pan the canvas to it too. Guarded by nonce so this only fires
  // once per failure, not on every render while the nonce stays the same.
  const revealedFailureNonce = useRef(0);
  useEffect(() => {
    const nonce = testRun?.errorRevealNonce;
    if (!nonce || revealedFailureNonce.current === nonce) return;
    const failedNodeId = [...testRunScope.failedNodeIds][0];
    if (!failedNodeId || !reactFlowInstance.current) return;
    revealedFailureNonce.current = nonce;
    reactFlowInstance.current.fitView({ nodes: [{ id: failedNodeId }], duration: 600, maxZoom: 1.5 });
  }, [testRun?.errorRevealNonce, testRunScope]);

  return (
    <div className={`canvasCard ${isLensOpen ? 'canvasCardLens' : ''}`}>
      <BindingLensNodeProvider value={lensNodeState}>
        <JointDeadEndProvider value={jointDeadEndNodeId}>
          <ReactFlow<CanvasNodeModel, CanvasEdgeModel>
            nodes={canvasNodes}
            edges={canvasEdges}
            proOptions={{ hideAttribution: true }}
            onInit={(instance) => {
              reactFlowInstance.current = instance;
              // The page holds the instance only to read the viewport and centre a
              // node, neither of which depends on the edge type parameter.
              onInit?.(instance as unknown as ReactFlowInstance<WorkflowNodeModel, WorkflowEdgeModel>);
              if (centerStartVersion && centeredStartVersion.current !== centerStartVersion) {
                centeredStartVersion.current = centerStartVersion;
                positionGraphNearTopLeft(instance, preparedNodes, restoredViewport?.zoom ?? 1);
              }
            }}
            nodeTypes={{ ...workflowNodeTypes, ...lensNodeTypes }}
            edgeTypes={{ ...workflowEdgeTypes, ...lensEdgeTypes }}
            onNodesChange={handleNodesChange}
            onEdgesChange={handleEdgesChange}
            onConnect={isEditLocked ? undefined : onConnect}
            // Cards set draggable: false, so a drag handler can only ever receive a
            // graph node — unlike double-click, which is guarded above.
            onNodeDragStart={onNodeDragStart as OnNodeDrag<CanvasNodeModel> | undefined}
            onNodeDrag={onNodeDrag as OnNodeDrag<CanvasNodeModel> | undefined}
            onNodeDragStop={onNodeDragStop as OnNodeDrag<CanvasNodeModel> | undefined}
            onNodeClick={handleNodeClick}
            onNodeContextMenu={handleNodeContextMenu}
            onNodeDoubleClick={isEditLocked ? undefined : handleNodeDoubleClick}
            onNodeMouseEnter={isLensOpen ? handleNodeMouseEnter : undefined}
            onNodeMouseLeave={isLensOpen ? handleNodeMouseLeave : undefined}
            onPaneClick={handlePaneClick}
            nodeDragThreshold={4}
            nodesDraggable
            nodesConnectable={false}
            elementsSelectable
            selectionOnDrag={false}
            selectionKeyCode='Shift'
            selectionMode={SelectionMode.Partial}
            onSelectionEnd={onSelectionEnd}
            multiSelectionKeyCode={['Meta', 'Control']}
            deleteKeyCode={null}
            panOnDrag
            zoomOnScroll
          >
            {children}
            {/* One top-left Panel hosts both the zoom Controls and the test-run
                debug controls (pause/play + speed, see TestRunDebugControls) as
                flex siblings, so the debug card docks to the right of Controls
                instead of below them — Controls' own position:absolute is
                neutralized (see .workflowControls in canvas-controls.css) so it
                participates in this flex row rather than positioning itself. */}
            <Panel position="top-left" className="canvasTopLeftPanel">
              {/* The binding views join the flow's own control strip in place of fit
                  view and the interactivity lock: they are canvas-wide view toggles
                  like the zoom buttons, and a second floating group of icons beside
                  them read as a separate feature. */}
              <Controls className="workflowControls" showFitView={false} showInteractive={false}>
                {bindingLens && (
                  <BindingLensControls
                    lensOpen={bindingLens.open}
                    tableOpen={bindingLens.tableOpen}
                    onToggleLens={bindingLens.onToggle}
                    onToggleTable={bindingLens.onToggleTable}
                  />
                )}
              </Controls>
              <TestRunDebugControls />
            </Panel>
            {jointSourceId && <JointPickingBar verdicts={jointVerdicts} onCancel={onCancelJoint} />}
            {/* The lens legend takes the same corner, and the lens rearranges the graph
                into cards the overview would not match. */}
            {!isLensOpen && <WorkflowMinimap fieldBindings={fieldBindings} isAboveLogsBar={hasOverlaidLogsBar}
              onFocusIssue={onFocusProblemNode} />}
            {isLensOpen && (
              <Panel position="bottom-right"
                className={hasOverlaidLogsBar ? 'bindingLensLegendPanelAboveLogs' : undefined}>
                <BindingLensLegend summary={lens.summary} isFocused={!!lensView.focusNodeId} />
              </Panel>
            )}
          </ReactFlow>
        </JointDeadEndProvider>
      </BindingLensNodeProvider>
    </div>
  );
}
