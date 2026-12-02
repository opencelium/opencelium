import { isGlobalReference } from '@entities/globalVariable/lib/globalReference';
import type { ConditionChild, ConditionConfig } from '../../components/condition-builder/conditionBuilder.types';
import { parseReference } from '../../components/request-editor/body-editor/bodyReference';

export type ConditionOperand =
	| { kind: 'reference'; reference: string }
	| { kind: 'text'; text: string };

export type ConditionRuleSummary = {
	left: ConditionOperand | null;
	operator: string | null;
	right: ConditionOperand | null;
};

export type ConditionJoin = 'and' | 'or';

/** The condition as built, without empty rules and groups; a group of one is its item. */
export type ConditionNode =
	| { kind: 'rule'; rule: ConditionRuleSummary }
	| { kind: 'group'; conjunction: ConditionJoin; isNegated: boolean; items: ConditionNode[] };

/** How much of the condition a card can show. */
export type ConditionDisplay =
	| { kind: 'empty' }
	/** One rule, shown in full with chips. */
	| { kind: 'rule'; rule: ConditionRuleSummary; isNegated: boolean }
	/** A few rules in one group, as a short formula. */
	| { kind: 'formula'; rules: ConditionRuleSummary[]; conjunction: ConditionJoin; isNegated: boolean }
	/** Too much for a line: only how many rules and groups. */
	| { kind: 'counts'; ruleCount: number; groupCount: number; conjunction: ConditionJoin };

export type ConditionSummary = {
	display: ConditionDisplay;
	/** The whole condition, for the hover text; null when there is nothing to show. */
	tree: ConditionNode | null;
	/** A loop's iterator name; null for an If. */
	iterator: string | null;
};

/** Beyond this many rules a formula no longer reads on a card. */
export const MAX_FORMULA_RULES = 3;

const WEBHOOK_RE = /^\$\{[^}]+\}$/;

const operandOf = (raw?: string): ConditionOperand | null => {
	const value = (raw ?? '').trim().replace(/^\{%\s*/, '').replace(/\s*%\}$/, '');
	if (!value) return null;
	if (parseReference(value) || isGlobalReference(value) || WEBHOOK_RE.test(value)) return { kind: 'reference', reference: value };
	return { kind: 'text', text: value };
};

/** The rules as built, without empty ones; a group of one is its item. */
export const conditionNodeOf = (child: ConditionChild): ConditionNode | null => {
	if (child.type === 'rule') {
		const rule = { left: operandOf(child.properties?.leftField), operator: child.properties?.operator || null,
			right: operandOf(child.properties?.rightField) };
		return rule.left || rule.right ? { kind: 'rule', rule } : null;
	}
	const items = (child.items ?? []).map(conditionNodeOf).filter((item): item is ConditionNode => !!item);
	const isNegated = !!child.properties?.not;
	if (!items.length) return null;
	if (items.length === 1 && !isNegated) return items[0];
	return { kind: 'group', conjunction: child.properties?.conjunction === '||' ? 'or' : 'and', isNegated, items };
};

const countRules = (node: ConditionNode): number =>
	node.kind === 'rule' ? 1 : node.items.reduce((sum, item) => sum + countRules(item), 0);
const countGroups = (node: ConditionNode): number =>
	node.kind === 'rule' ? 0 : node.items.reduce((sum, item) => sum + countGroups(item), 0) + 1;

const displayOf = (tree: ConditionNode | null): ConditionDisplay => {
	if (!tree) return { kind: 'empty' };
	if (tree.kind === 'rule') return { kind: 'rule', rule: tree.rule, isNegated: false };
	const rules = tree.items.flatMap((item) => item.kind === 'rule' ? [item.rule] : []);
	const isFlat = rules.length === tree.items.length;
	if (isFlat && rules.length === 1) return { kind: 'rule', rule: rules[0], isNegated: tree.isNegated };
	if (isFlat && rules.length <= MAX_FORMULA_RULES) {
		return { kind: 'formula', rules, conjunction: tree.conjunction, isNegated: tree.isNegated };
	}
	// The root group holds the rules; only the groups inside it count as groups.
	return { kind: 'counts', ruleCount: countRules(tree), groupCount: countGroups(tree) - 1, conjunction: tree.conjunction };
};

/**
 * An operator's condition as the views show it: the rules the builder made, not
 * the expression serialised from them, which reads as `({%#C77E7E.(response)…`.
 */
export const summarizeCondition = (config: ConditionConfig | undefined): ConditionSummary | null => {
	if (!config?.tree) return null;
	const tree = conditionNodeOf(config.tree);
	return { display: displayOf(tree), tree, iterator: config.operatorType === 'loop' ? config.iterator || null : null };
};
