import { Button, Modal } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Loading } from '@shared/ui/primitives/Loading/Loading';
import { Typography } from '@shared/ui/primitives/Typography';
import { MethodDetailViewStateProvider, MethodLogDetails } from '@features/logs';
import '../../dialogHeader.css';
import './ResponseDialog.css';
import type { WorkflowNodeModel } from '../../../types/workflow.types';
import { useTestRun } from '../../../test-run/useTestRun';
import { EditorWindowFrame } from '../../../editor-window/EditorWindowFrame';
import { selectWindowStyle, useWorkflowViewStore } from '../../../views/workflowViewStore';
import { useLiveResponseLookup } from './useLiveResponseLookup';
import { ResponseStaticContent } from './ResponseStaticContent';
import { ResponseFocusView } from './focus/ResponseFocusView';

type Props = {
  open: boolean;
  node: WorkflowNodeModel | null;
  // nodeId -> workflow tree-path index (see index.tsx's nodeIndexById) and
  // indexPath -> enclosing-LOOP-ancestor indexPaths (outermost first) — both
  // needed to correlate this canvas node with its live execution element.
  nodeIndexById: Map<string, string>;
  loopAncestorsByIndexPath: Map<string, string[]>;
  onClose: () => void;
  /** Shown beside the request being edited in the drawer, opening and closing with it. */
  isAside?: boolean;
};

export function ResponseDialog({ open, node, nodeIndexById, loopAncestorsByIndexPath, onClose, isAside = false }: Props) {
  const { t } = useI18n('workflow');
  const testRun = useTestRun();
  const windowStyle = useWorkflowViewStore(selectWindowStyle);

  const indexPath = node ? nodeIndexById.get(node.id) : undefined;
  const isPaused = testRun?.isPaused ?? false;
  const { liveElementId, isResolving } = useLiveResponseLookup(
    open,
    node,
    indexPath,
    isPaused,
    testRun?.liveGraphStatus,
    testRun?.logTree,
    loopAncestorsByIndexPath,
  );

  if (!open || !node) return null;

  const title = liveElementId
    ? <span style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
      {t('methodConfig.response')}
      <Typography variant="caption" isSubtle isBold>{t('methodConfig.liveBadge')}</Typography>
    </span>
    : t('methodConfig.response');
  const content = isResolving
    ? <div style={{ display: 'flex', justifyContent: 'center', padding: 40 }}><Loading size="md" /></div>
    : liveElementId
      ? <div data-testid="workflow-response-dialog-live">
        <MethodDetailViewStateProvider>
          <MethodLogDetails id={liveElementId} depth={0} path={`response-dialog:${node.id}`} />
        </MethodDetailViewStateProvider>
      </div>
      : windowStyle === 'focus' && !isAside ? <ResponseFocusView node={node} />
        : <ResponseStaticContent node={node} />;
  const closeButton = (
    <Button key="close" type="primary" onClick={onClose} data-testid="workflow-response-dialog-close">
      {t('actions.close')}
    </Button>
  );

  if (windowStyle !== 'modal') {
    return (
      <EditorWindowFrame node={node} activeTab="response" title={title} testId="workflow-response-window"
        slot={isAside ? 'aside' : 'main'} onClose={isAside ? undefined : onClose}
        footer={isAside ? undefined : closeButton}>
        {content}
      </EditorWindowFrame>
    );
  }

  return (
    <Modal
      open={open}
      onCancel={onClose}
      width="94vw"
      style={{ top: 18 }}
      destroyOnHidden
      title={title}
      className="wfDialog"
      closeIcon={<span className="wfDialogClose">×</span>}
      styles={isResolving ? undefined : { body: { paddingTop: 8, height: 'calc(100vh - 191px)', overflow: 'auto' } }}
      footer={[closeButton]}
    >
      {content}
    </Modal>
  );
}
