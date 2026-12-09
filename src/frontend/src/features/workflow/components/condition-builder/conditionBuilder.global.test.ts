import { describe, expect, it } from 'vitest';
import {
	conditionTreeToExpression,
	getSourceFromField,
	validateConditionTreeWithErrors,
} from './conditionBuilder.utils';
import { getStrayIterators } from '@entities/globalVariable/lib/globalReference';
import { generateTreeByExpression } from './conditionExpressionParser';
import type { ConditionGroup, ConditionRule } from './conditionBuilder.types';

const rule = (leftField: string, operator: string, rightField?: string): ConditionGroup => ({
	id: 'g', type: 'group', properties: { conjunction: '&&' },
	items: [{ id: 'r', type: 'rule', properties: { leftField, operator: operator as never, rightField } }],
});

const firstRule = (group: ConditionGroup | null) => group?.items?.[0] as ConditionRule | undefined;

describe('global variables in conditions', () => {
	it('recognises a global reference as its own source', () => {
		expect(getSourceFromField('{{global.maxItems}}')).toBe('global');
		expect(getSourceFromField('{{global.tenants[0].id}}')).toBe('global');
		expect(getSourceFromField("{{global.x}} plus text")).toBe('constant');
	});

	it('writes a global operand unquoted and reads it back', () => {
		const expression = conditionTreeToExpression(rule('{{global.maxItems}}', '>', '5'), 'if');
		expect(expression).toContain('{{global.maxItems}} >');
		expect(expression).not.toContain("'{{global.maxItems}}'");
		expect(firstRule(generateTreeByExpression(expression, 'if'))?.properties?.leftField).toBe('{{global.maxItems}}');
	});

	it('loops over a global array', () => {
		const expression = conditionTreeToExpression(rule('{{global.tenants}}', 'for'), 'loop');
		expect(expression).toBe('for {{global.tenants}}');
		expect(firstRule(generateTreeByExpression(expression, 'loop'))?.properties?.leftField).toBe('{{global.tenants}}');
	});

	it('loops over a field of a global and keeps the path through the round trip', () => {
		const expression = conditionTreeToExpression(rule('{{global.devices.new_devices}}', 'for'), 'loop');
		expect(expression).toBe('for {{global.devices.new_devices}}');
		expect(firstRule(generateTreeByExpression(expression, 'loop'))?.properties?.leftField)
			.toBe('{{global.devices.new_devices}}');
	});

	// a path that names the iterator of a loop, or a quoted key, is a reference like any other:
	// quoting it would turn the operand into the text of the reference
	it('writes a path with an iterator or a quoted key unquoted', () => {
		expect(getSourceFromField('{{global.devices.new_devices[i].hostname}}')).toBe('global');
		expect(conditionTreeToExpression(rule('{{global.devices.new_devices[i].hostname}}', '=', 'dev3'), 'if'))
			.toContain('{{global.devices.new_devices[i].hostname}} =');
		expect(conditionTreeToExpression(rule("{{global.regions['eu-west'].url}}", 'NotEmpty'), 'if'))
			.not.toContain("'{{global.regions");
	});

	it('asks whether a field of a global is empty', () => {
		const expression = conditionTreeToExpression(rule('{{global.devices.deleted_devices}}', 'IsEmpty'), 'if');
		expect(expression).toBe('({{global.devices.deleted_devices}} IsEmpty)');
		expect(firstRule(generateTreeByExpression(expression, 'if'))?.properties?.leftField)
			.toBe('{{global.devices.deleted_devices}}');
	});

	it('names the iterators of a global operand that no surrounding loop has', () => {
		expect(getStrayIterators('{{global.devices.list[i].host}}', ['i'])).toEqual([]);
		expect(getStrayIterators('{{global.devices.list[j].tags[i]}}', ['i'])).toEqual(['j']);
		expect(getStrayIterators('{{global.csv[k]~}}', [])).toEqual(['k']);
		// a quoted single letter reads as a key where no loop has that iterator
		expect(getStrayIterators("{{global.regions['j'].url}}", [])).toEqual([]);
		expect(getStrayIterators('#1a2b3c.(response).body.$.items[i]', [])).toEqual([]);
	});

	it("does not save a loop whose source walks the loop's own iterator", () => {
		// the loop at 1_0 has iterator j; its parent loop has i
		const ownIterator = rule('{{global.tenants[i].regions[j]}}', 'for');
		expect(validateConditionTreeWithErrors(ownIterator, 'loop', ['i']).isValid).toBe(false);
		const outerIterator = rule('{{global.tenants[i].regions}}', 'for');
		expect(validateConditionTreeWithErrors(outerIterator, 'loop', ['i']).isValid).toBe(true);
	});

	it('does not save an IF whose operand walks an iterator outside its loops', () => {
		const ifRule = (leftField: string): ConditionGroup => ({
			id: 'g', type: 'group', properties: {},
			items: [{ id: 'r', type: 'rule', properties: { leftField, operator: 'NotEmpty' as never } }],
		});
		expect(validateConditionTreeWithErrors(ifRule('{{global.devices[i].host}}'), 'if', ['i']).isValid).toBe(true);
		expect(validateConditionTreeWithErrors(ifRule('{{global.devices[i].host}}'), 'if', []).isValid).toBe(false);
	});
});
