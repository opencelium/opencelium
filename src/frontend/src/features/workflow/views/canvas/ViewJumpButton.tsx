import { useContext } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { WorkflowNodeModel } from '../../types/workflow.types';
import { isMethodNodeType } from '../../utils/methodNodeTypes';
import { ViewStepActionsContext } from './ViewStepActionsContext';

/**
 * Adds a jump from a method, or removes the one it has — never both, as on the
 * flow canvas, since a method has at most one jump.
 */
export function ViewJumpButton({ node }: { node: WorkflowNodeModel }) {
	const { t } = useI18n('workflow');
	const joints = useContext(ViewStepActionsContext)?.joints;
	if (!joints || !isMethodNodeType(node.type)) return null;

	if (node.data.jump) {
		return <Tooltip content={t('actions.removeJoint')}>
			<IconButton type='text' size='xs' iconProps={{ name: 'unlink', size: 14 }} ariaLabel={t('actions.removeJoint')}
				testId='workflow-view-toolbar-remove-jump' onClick={() => joints.onRemove(node.id)} />
		</Tooltip>;
	}
	const hasNoTarget = joints.deadEndNodeId === node.id;
	const label = hasNoTarget ? t('joint.noTargets') : t('actions.addJoint');
	return <Tooltip content={label}>
		<IconButton type='text' size='xs' iconProps={{ name: 'link', size: 14 }} ariaLabel={t('actions.addJoint')}
			disabled={hasNoTarget} testId='workflow-view-toolbar-add-jump' onClick={() => joints.onStart(node.id)} />
	</Tooltip>;
}
