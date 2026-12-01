import { describe, expect, it } from 'vitest';
import type { ConditionChild, ConditionConfig } from '../../components/condition-builder/conditionBuilder.types';
import { summarizeCondition } from './conditionSummary';
import { conditionLines, formulaText, fullOperand, shortOperand } from './conditionText';

const rule = (id: string, leftField: string, operator: string, rightField?: string): ConditionChild =>
	({ id, type: 'rule', properties: { leftField, operator: operator as never, rightField } });
const group = (id: string, conjunction: '&&' | '||', items: ConditionChild[], not = false): ConditionChild =>
	({ id, type: 'group', properties: { conjunction, not }, items });
const ifOf = (tree: ConditionChild): ConditionConfig =>
	({ operatorType: 'if', expression: '', tree: tree as ConditionConfig['tree'] });

const ID = '{%#C77E7E.(response).body.$.[i].id%}';
const EMAIL = '#C77E7E.(response).body.$.[i].email';
const labels = { methodLabel: (color: string) => color === '#C77E7E' ? 'GetAllUser' : undefined,
	webhook: 'Webhook', global: 'Global' };
const t = (key: string) => key.split('.').pop() ?? key;

describe('summarizeCondition', () => {
	it('shows one rule in full, even inside a group of one', () => {
		const summary = summarizeCondition(ifOf(group('root', '&&', [group('g', '||', [rule('r', ID, '=', '1')])])));
		expect(summary?.display).toEqual({ kind: 'rule', isNegated: false, rule: {
			left: { kind: 'reference', reference: '#C77E7E.(response).body.$.[i].id' }, operator: '=',
			right: { kind: 'text', text: '1' } } });
	});

	it('shows up to three rules of one group as a formula of field names', () => {
		const summary = summarizeCondition(ifOf(group('root', '&&', [rule('a', ID, '=', '1'), rule('b', EMAIL, 'NotEmpty')])));
		expect(summary?.display.kind).toBe('formula');
		if (summary?.display.kind !== 'formula') return;
		expect(formulaText(summary.display.rules, summary.display.conjunction, false, shortOperand(labels), t))
			.toBe('id = "1" && email notEmpty');
	});

	it('only counts rules and groups past three rules or with groups inside', () => {
		const nested = group('root', '||', [group('g', '&&', [rule('a', ID, '=', '1'), rule('b', EMAIL, 'NotEmpty')]),
			rule('c', EMAIL, '!=', 'x')]);
		const summary = summarizeCondition(ifOf(nested));
		expect(summary?.display).toEqual({ kind: 'counts', ruleCount: 3, groupCount: 1, conjunction: 'or' });
		expect(conditionLines(summary!.tree!, fullOperand(labels), t)).toEqual([
			'(GetAllUser · [i].id = "1" && GetAllUser · [i].email notEmpty)',
			'|| GetAllUser · [i].email ≠ "x"',
		]);
		const flat = group('root', '&&', ['a', 'b', 'c', 'd'].map((id) => rule(id, ID, '=', id)));
		expect(summarizeCondition(ifOf(flat))?.display).toMatchObject({ kind: 'counts', ruleCount: 4, groupCount: 0 });
	});

	it('names a loop\'s iterator', () => {
		const loop: ConditionConfig = { operatorType: 'loop', iterator: 'i', expression: '',
			tree: { id: 'root', type: 'group', items: [rule('r', '#C77E7E.(response).body.$', 'for') as never] } };
		expect(summarizeCondition(loop)).toMatchObject({ iterator: 'i', display: { kind: 'rule' } });
	});

	it('has nothing to show without rules', () => {
		expect(summarizeCondition(ifOf(group('root', '&&', [group('g', '&&', [])])))?.display).toEqual({ kind: 'empty' });
		expect(summarizeCondition(undefined)).toBeNull();
	});
});
