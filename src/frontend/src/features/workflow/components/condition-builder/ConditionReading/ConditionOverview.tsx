import { useMemo } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import type { MethodWithId } from '../../../types/connection';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../../types/workflow.types';
import { conditionNodeOf } from '../../../views/model/conditionSummary';
import { conditionLines, fullOperand, operatorText } from '../../../views/model/conditionText';
import { createMethodLabelByColor, ReferenceSourceContext,
	useReferenceSourceLabels } from '../../reference-chip/ReferenceSourceContext';
import { LOOP_OPERATOR_LABEL_KEYS, type ConditionGroup, type LoopOperatorName } from '../conditionBuilder.types';
import { ConditionReadingLine } from './ConditionReading';

type Props = {
	tree: ConditionGroup;
	operatorType: 'if' | 'loop';
	iterator: string;
	nodeId: string;
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	methods: MethodWithId[];
};

const isLoopOperator = (operator: string): operator is LoopOperatorName => operator in LOOP_OPERATOR_LABEL_KEYS;

function OverviewLines({ tree, operatorType, iterator }: Pick<Props, 'tree' | 'operatorType' | 'iterator'>) {
	const { t } = useI18n('workflow');
	const format = fullOperand(useReferenceSourceLabels());
	const condition = conditionNodeOf(tree);
	if (!condition) return <p className='conditionOverviewEmpty'>{t('views.card.noCondition')}</p>;
	if (operatorType === 'if') {
		return <div className='conditionOverviewLines'>
			{conditionLines(condition, format, t).map((line, index) => <span key={index}>{line}</span>)}
		</div>;
	}
	// A loop has one rule: what it iterates over and how.
	const rule = condition.kind === 'rule' ? condition.rule : null;
	const operator = rule?.operator ?? '';
	return <div className='conditionOverviewLines'>
		<span>{[t('views.card.iteratorIn', { iterator }), rule?.left && format(rule.left)].filter(Boolean).join(' ')}</span>
		{operator && <span className='conditionOverviewMuted'>
			{isLoopOperator(operator) ? t(LOOP_OPERATOR_LABEL_KEYS[operator]) : operatorText(operator, t)}
		</span>}
	</div>;
}

/**
 * An operator's condition as text, for a window too small for its editor: the
 * whole condition as the card's hover shows it, and for an If what it does.
 */
export function ConditionOverview({ methods, tree, operatorType, iterator, nodeId, nodes, edges }: Props) {
	const methodLabel = useMemo(() => createMethodLabelByColor(methods), [methods]);
	return <ReferenceSourceContext.Provider value={methodLabel}>
		<div className='conditionOverview' data-testid='workflow-condition-overview'>
			<OverviewLines tree={tree} operatorType={operatorType} iterator={iterator} />
			{operatorType === 'if' && <ConditionReadingLine tree={tree} nodeId={nodeId} nodes={nodes} edges={edges} />}
		</div>
	</ReferenceSourceContext.Provider>;
}
