import { useCallback } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import type { LensInvalidReason } from '../lens/bindingLens.types';
import { extractConnectorErrorReason } from '../connector-status/ConnectorStatusDot/connectorStatusDot.utils';
import type { WorkflowProblem } from './workflowProblems';

const REASON_KEY: Record<LensInvalidReason, string> = {
	'out-of-scope': 'bindingLens.reasonOutOfScope',
	'missing-method': 'bindingLens.reasonMissingMethod',
	'missing-variable': 'bindingLens.reasonMissingVariable',
};

/** Reuses the copy the node badges and the binding lens already show for the same problem. */
export const useWorkflowProblemText = () => {
	const { t } = useI18n('workflow');
	return useCallback((problem: WorkflowProblem): string => {
		switch (problem.kind) {
			case 'validation': return problem.message;
			case 'test-run': return problem.message ?? t('minimap.problems.testRunFailed');
			case 'connector':
				return problem.lastError
					? t('sidebar.connectorStatus.failedWithReason', { reason: extractConnectorErrorReason(problem.lastError) })
					: t(problem.status === 'DOWN' ? 'sidebar.connectorStatus.down' : 'sidebar.connectorStatus.authFailed');
			case 'binding':
				return t('minimap.problems.binding', { count: problem.count, reason: t(REASON_KEY[problem.reason]) });
			case 'unknown-path':
				return t('minimap.problems.unknownPath', { count: problem.count });
			case 'invalid-path':
				return t('minimap.problems.invalidPath', { count: problem.count });
			case 'stray-iterator':
				return t('minimap.problems.strayIterator', { count: problem.iterators.length,
					iterators: problem.iterators.map((iterator) => `[${iterator}]`).join(', ') });
			case 'operator-unconfigured':
				return t(`minimap.problems.${problem.operator === 'if' ? 'ifUnconfigured' : 'loopUnconfigured'}`);
			default: {
				const _exhaustive: never = problem;
				return _exhaustive;
			}
		}
	}, [t]);
};
