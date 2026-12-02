import type { ViewStep } from '../../../views/model/viewSteps';
import type { ConditionNode, ConditionRuleSummary } from '../../../views/model/conditionSummary';
import { hasRightOperand, ruleText, type OperandFormat } from '../../../views/model/conditionText';
import { IF_OPERATOR_LABEL_KEYS, type IfOperatorName } from '../conditionBuilder.types';

type Translate = (key: string, options?: Record<string, unknown>) => string;

/** The steps an If leads to: the first one in its true branch and the one after the If. */
export type IfBranchSteps = { onTrue: ViewStep | null; next: ViewStep | null };

/**
 * Read from the steps in execution order. Only a step on the If's own level is
 * "the next step": when the If ends a loop body or a branch, what follows is
 * decided by the operator around it, not by this condition.
 */
export const ifBranchSteps = (steps: ViewStep[], ifId: string): IfBranchSteps => {
	const at = steps.findIndex((step) => step.id === ifId);
	if (at < 0) return { onTrue: null, next: null };
	const { depth } = steps[at];
	const following = steps[at + 1];
	const after = steps.slice(at + 1).find((step) => step.depth <= depth);
	return {
		onTrue: following && following.depth > depth ? following : null,
		next: after && after.depth === depth ? after : null,
	};
};

const isIfOperator = (operator: string): operator is IfOperatorName => operator in IF_OPERATOR_LABEL_KEYS;

const ruleSentence = (rule: ConditionRuleSummary, format: OperandFormat, t: Translate) => {
	const operator = rule.operator;
	if (!operator || !isIfOperator(operator)) return ruleText(rule, format, t);
	const key = IF_OPERATOR_LABEL_KEYS[operator].split('.').pop();
	return t(`conditionBuilder.reading.rules.${key}`, {
		left: rule.left ? format(rule.left) : '…',
		right: hasRightOperand(rule) && rule.right ? format(rule.right) : '…',
	});
};

/** The condition in words: operators as phrases, groups joined by "and"/"or", nested groups in brackets. */
export const conditionSentence = (node: ConditionNode, format: OperandFormat, t: Translate,
	isNested = false): string => {
	if (node.kind === 'rule') return ruleSentence(node.rule, format, t);
	const join = ` ${t(node.conjunction === 'or' ? 'conditionBuilder.reading.or' : 'conditionBuilder.reading.and')} `;
	const inner = node.items.map((item) => conditionSentence(item, format, t, true)).join(join);
	if (node.isNegated) return t('conditionBuilder.reading.not', { condition: inner });
	return isNested && node.items.length > 1 ? `(${inner})` : inner;
};

export const stepName = (step: ViewStep, t: Translate) => {
	switch (step.kind) {
		case 'if': return t('conditionBuilder.reading.ifStep');
		case 'loop': return t('conditionBuilder.reading.loopStep');
		case 'start':
		case 'method': return step.label;
		default: {
			const _exhaustive: never = step.kind;
			return _exhaustive;
		}
	}
};

/** "If …, it continues with A on true, otherwise with B." */
export const ifReading = (condition: string, branches: IfBranchSteps, t: Translate) => t('conditionBuilder.reading.if', {
	condition,
	onTrue: branches.onTrue
		? t('conditionBuilder.reading.onTrue', { step: stepName(branches.onTrue, t) })
		: t('conditionBuilder.reading.onTrueEmpty'),
	otherwise: branches.next
		? t('conditionBuilder.reading.otherwise', { step: stepName(branches.next, t) })
		: t('conditionBuilder.reading.otherwiseSkip'),
});
