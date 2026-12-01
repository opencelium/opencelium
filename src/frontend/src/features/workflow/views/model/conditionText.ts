import { UNARY_IF_OPERATORS, type IfOperatorName } from '../../components/condition-builder/conditionBuilder.types';
import { describeWorkflowReference } from '../../components/reference-chip/describeWorkflowReference';
import type { ReferenceSourceLabels } from '../../components/reference-chip/ReferenceSourceContext';
import type { ConditionJoin, ConditionNode, ConditionOperand, ConditionRuleSummary } from './conditionSummary';

type Translate = (key: string, options?: Record<string, unknown>) => string;

const SYMBOLS: Record<string, string> = { '=': '=', '!=': '≠', '>': '>', '>=': '≥', '<': '<', '<=': '≤' };

/** Short words for the operators without a symbol; keys under views.card.operators. */
const WORD_KEYS: Record<string, string> = {
	Like: 'like', NotLike: 'notLike', Contains: 'contains', NotContains: 'notContains',
	ContainsSubStr: 'contains', NotContainsSubStr: 'notContains', AllowList: 'in', DenyList: 'notIn',
	IsTypeOf: 'isType', PropertyExists: 'exists', PropertyNotExists: 'missing', RegExp: 'matches',
	IsEmpty: 'empty', NotEmpty: 'notEmpty', IsNull: 'null', NotNull: 'notNull',
};

export const joinSymbol = (join: ConditionJoin) => join === 'or' ? '||' : '&&';

export const operatorText = (operator: string | null, t: Translate) => {
	if (!operator) return '';
	if (SYMBOLS[operator]) return SYMBOLS[operator];
	return WORD_KEYS[operator] ? t(`views.card.operators.${WORD_KEYS[operator]}`) : operator;
};

export const hasRightOperand = (rule: ConditionRuleSummary) =>
	!!rule.right && !(rule.operator && UNARY_IF_OPERATORS.has(rule.operator as IfOperatorName));

export type OperandFormat = (operand: ConditionOperand) => string;

/** The field alone (`id` for `GetAllUser · [i].id`), for a formula that has to fit a card. */
export const shortOperand = (labels: ReferenceSourceLabels): OperandFormat => (operand) => {
	if (operand.kind === 'text') return `"${operand.text}"`;
	const { source, path } = describeWorkflowReference(operand.reference, labels);
	const last = path.split('.').filter(Boolean).pop() ?? path;
	return last === '$' ? source ?? path : last;
};

/** Step and path (`GetAllUser · [i].id`), for the hover text. */
export const fullOperand = (labels: ReferenceSourceLabels): OperandFormat => (operand) => {
	if (operand.kind === 'text') return `"${operand.text}"`;
	const { source, path } = describeWorkflowReference(operand.reference, labels);
	return source ? `${source} · ${path}` : path;
};

export const ruleText = (rule: ConditionRuleSummary, format: OperandFormat, t: Translate) =>
	[rule.left && format(rule.left), operatorText(rule.operator, t), hasRightOperand(rule) && rule.right && format(rule.right)]
		.filter(Boolean).join(' ');

const nodeText = (node: ConditionNode, format: OperandFormat, t: Translate, isNested: boolean): string => {
	if (node.kind === 'rule') return ruleText(node.rule, format, t);
	const inner = node.items.map((item) => nodeText(item, format, t, true)).join(` ${joinSymbol(node.conjunction)} `);
	const grouped = isNested || node.isNegated ? `(${inner})` : inner;
	return node.isNegated ? `${t('views.card.not')} ${grouped}` : grouped;
};

/** The whole condition, one top-level item per line, each after the first led by its && or ||. */
export const conditionLines = (tree: ConditionNode, format: OperandFormat, t: Translate): string[] => {
	if (tree.kind === 'rule' || tree.isNegated) return [nodeText(tree, format, t, false)];
	return tree.items.map((item, index) => {
		const text = nodeText(item, format, t, true);
		return index ? `${joinSymbol(tree.conjunction)} ${text}` : text;
	});
};

export const formulaText = (rules: ConditionRuleSummary[], join: ConditionJoin, isNegated: boolean,
	format: OperandFormat, t: Translate) => {
	const inner = rules.map((rule) => ruleText(rule, format, t)).join(` ${joinSymbol(join)} `);
	return isNegated ? `${t('views.card.not')} (${inner})` : inner;
};
