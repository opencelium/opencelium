import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import { ReferenceChip } from '@shared/ui/reference-chip/ReferenceChip';
import { describeWorkflowReference } from '../../components/reference-chip/describeWorkflowReference';
import { useReferenceSourceLabels } from '../../components/reference-chip/ReferenceSourceContext';
import type { ConditionDisplay, ConditionOperand, ConditionSummary } from '../model/conditionSummary';
import { conditionLines, formulaText, fullOperand, hasRightOperand, operatorText,
	shortOperand } from '../model/conditionText';

function Operand({ operand }: { operand: ConditionOperand }) {
	const labels = useReferenceSourceLabels();
	return operand.kind === 'reference'
		? <ReferenceChip {...describeWorkflowReference(operand.reference, labels)} />
		: <span className='workflowViewConditionText'>"{operand.text}"</span>;
}

function ConditionLine({ display, iterator }: { display: ConditionDisplay; iterator: string | null }) {
	const { t } = useI18n('workflow');
	const labels = useReferenceSourceLabels();
	switch (display.kind) {
		case 'empty': return <span className='workflowViewConditionMuted'>{t('views.card.noCondition')}</span>;
		case 'rule': {
			const { rule } = display;
			return <span className='workflowViewConditionRule'>
				{iterator !== null && <span className='workflowViewConditionOperator'>
					{t('views.card.iteratorIn', { iterator })}
				</span>}
				{display.isNegated && <span className='workflowViewConditionOperator'>{t('views.card.not')}</span>}
				{rule.left && <Operand operand={rule.left} />}
				{iterator === null && rule.operator && <span className='workflowViewConditionOperator'>
					{operatorText(rule.operator, t)}
				</span>}
				{iterator === null && hasRightOperand(rule) && rule.right && <Operand operand={rule.right} />}
			</span>;
		}
		case 'formula': return <span className='workflowViewConditionFormula'>
			{formulaText(display.rules, display.conjunction, display.isNegated, shortOperand(labels), t)}
		</span>;
		case 'counts': return <span className='workflowViewConditionCounts'>
			{[t('views.card.conditionCount', { count: display.ruleCount }),
				display.groupCount > 0 && t('views.card.groupCount', { count: display.groupCount }),
				t(display.conjunction === 'or' ? 'views.card.joinOr' : 'views.card.joinAnd')].filter(Boolean).join(' · ')}
		</span>;
		default: {
			const _exhaustive: never = display;
			return _exhaustive;
		}
	}
}

/**
 * An If's condition or a Loop's source on a card: one rule in full, a few as a
 * short formula, more only as counts. The whole condition shows on hover.
 */
export function ViewStepCondition({ summary }: { summary: ConditionSummary | null }) {
	const { t } = useI18n('workflow');
	const labels = useReferenceSourceLabels();
	const line = <ConditionLine display={summary?.display ?? { kind: 'empty' }} iterator={summary?.iterator ?? null} />;
	if (!summary?.tree) return line;
	const lines = conditionLines(summary.tree, fullOperand(labels), t);
	return <Tooltip content={<span className='workflowViewConditionTooltip'>
		{lines.map((text, index) => <span key={index}>{text}</span>)}
	</span>}>
		<span className='workflowViewConditionHover' data-testid='workflow-view-condition'>{line}</span>
	</Tooltip>;
}
