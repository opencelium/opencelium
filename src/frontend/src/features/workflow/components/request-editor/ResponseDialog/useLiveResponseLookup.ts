import { useEffect, useRef, useState } from 'react';
import { resolveTraceTarget, type LiveLogTree } from '@features/logs';
import type { WorkflowNodeModel } from '../../../types/workflow.types';
import type { LiveGraphStatus } from '../../../test-run/liveGraphStatus';
import { resolveCurrentLoopIndex } from '../../../test-run/liveGraphStatus';

// While paused, a node that actually ran this test can show what really
// happened instead of the static sample response configured on the
// connector — same data, same endpoint (getMethodDetails) as expanding a row
// in the Execution Logs panel, resolved via the same resolveTraceTarget walk
// used there (see prefetchPauseTracePath), just anchored to whichever node
// was double-clicked/right-clicked rather than the exact paused-on step —
// which is why the loop-iteration context has to be derived from
// liveGraphStatus's per-loop "current iteration" (resolveCurrentLoopIndex)
// instead of reusing TestRunContext.currentStep (that's only ever the ONE
// step the animation is frozen on).
export function useLiveResponseLookup(
  open: boolean,
  node: WorkflowNodeModel | null,
  indexPath: string | undefined,
  isPaused: boolean,
  liveGraphStatus: LiveGraphStatus | undefined,
  logTree: LiveLogTree | undefined,
  loopAncestorsByIndexPath: Map<string, string[]>,
): { liveElementId: string | null; isResolving: boolean } {
  const nodeStatus = indexPath ? liveGraphStatus?.[indexPath] : undefined;
  const hasLiveExecution =
    open && isPaused && !!indexPath && !!logTree && (nodeStatus?.status === 'COMPLETE' || nodeStatus?.status === 'FAIL');
  const loopIndex =
    indexPath && liveGraphStatus ? resolveCurrentLoopIndex(indexPath, loopAncestorsByIndexPath, liveGraphStatus) : '';
  const sessionKey = hasLiveExecution && node ? `${node.id}:${indexPath}:${loopIndex}` : null;

  const [state, setState] = useState<{ sessionKey: string | null; id: string | null; resolving: boolean }>({
    sessionKey: null,
    id: null,
    resolving: false,
  });
  const activeSessionRef = useRef<string | null>(null);

  useEffect(() => {
    if (!sessionKey || !indexPath || !logTree) return;
    if (activeSessionRef.current === sessionKey) return;
    activeSessionRef.current = sessionKey;
    setState({ sessionKey, id: null, resolving: true });
    // No separate `cancelled` flag here — see useLiveReferenceValue.ts's
    // comment on the exact same pattern for why activeSessionRef alone is
    // the correct (and only correct) staleness check.
    void resolveTraceTarget(logTree, { indexPath, loopIndex }, [{ indexPath, loopIndex }]).then((leaf) => {
      if (activeSessionRef.current !== sessionKey) return;
      setState({ sessionKey, id: leaf?.type === 'OPERATION' ? leaf.id : null, resolving: false });
    });
  }, [sessionKey, indexPath, loopIndex, logTree]);

  if (!hasLiveExecution) return { liveElementId: null, isResolving: false };
  if (state.sessionKey !== sessionKey) return { liveElementId: null, isResolving: true };
  return { liveElementId: state.id, isResolving: state.resolving };
}
