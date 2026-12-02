import { useMemo } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import type { MethodWithId } from '../../../types/connection';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../../types/workflow.types';
import { conditionNodeOf } from '../../../views/model/conditionSummary';
import { fullOperand } from '../../../views/model/conditionText';
import { buildViewSteps } from '../../../views/model/viewSteps';
import { createMethodLabelByColor, ReferenceSourceContext,
	useReferenceSourceLabels } from '../../reference-chip/ReferenceSourceContext';
import type { ConditionGroup } from '../conditionBuilder.types';
import { conditionSentence, ifBranchSteps, ifReading } from './conditionReadingText';
import './conditionReading.css';

type Props = {
	tree: ConditionGroup;
	nodeId: string;
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	/** The workflow's methods, to name the step each field link reads from. */
	methods: MethodWithId[];
};

/** The sentence alone; needs a ReferenceSourceContext above it to name the linked steps. */
export function ConditionReadingLine({ tree, nodeId, nodes, edges }: Omit<Props, 'methods'>) {
	const { t } = useI18n('workflow');
	const labels = useReferenceSourceLabels();
	const branches = useMemo(() => ifBranchSteps(buildViewSteps(nodes, edges), nodeId), [edges, nodeId, nodes]);
	const condition = conditionNodeOf(tree);
	if (!condition) return null;
	return <p className='conditionReading' data-testid='workflow-condition-reading'>
		<span className='conditionReadingLabel'>{t('conditionBuilder.reading.label')}</span>
		{ifReading(conditionSentence(condition, fullOperand(labels), t), branches, t)}
	</p>;
}

/**
 * The If's condition as one sentence, updated while it is edited: what is
 * compared, in words, and which step runs on true and otherwise.
 */
export function ConditionReading({ methods, ...props }: Props) {
	const methodLabel = useMemo(() => createMethodLabelByColor(methods), [methods]);
	return <ReferenceSourceContext.Provider value={methodLabel}>
		<ConditionReadingLine {...props} />
	</ReferenceSourceContext.Provider>;
}
