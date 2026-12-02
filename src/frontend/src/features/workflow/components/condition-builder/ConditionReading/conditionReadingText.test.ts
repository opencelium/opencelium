import { describe, expect, it } from 'vitest';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../../types/workflow.types';
import { conditionNodeOf, type ConditionNode } from '../../../views/model/conditionSummary';
import type { OperandFormat } from '../../../views/model/conditionText';
import { buildViewSteps, type ViewStep, type ViewStepKind } from '../../../views/model/viewSteps';
import type { ConditionChild } from '../conditionBuilder.types';
import { conditionSentence, ifBranchSteps, ifReading } from './conditionReadingText';

// Echoes the key's last part and its values, so a test reads which phrase was picked with what.
const t = (key: string, options?: Record<string, unknown>) => {
	const name = key.split('.').pop() ?? key;
	if (!options) return name;
	return `${name}(${Object.values(options).join(', ')})`;
};
// Plain names here read as typed text; the formatter shows them bare, a real format would chip or quote them.
const format: OperandFormat = (operand) => operand.kind === 'text' ? operand.text : operand.reference;

const rule = (leftField: string, operator: string, rightField = ''): ConditionChild =>
	({ id: leftField, type: 'rule', properties: { leftField, operator, rightField } }) as ConditionChild;
const group = (conjunction: '&&' | '||', items: ConditionChild[], not = false): ConditionChild =>
	({ id: 'g', type: 'group', properties: { conjunction, not }, items });
const sentence = (child: ConditionChild) => conditionSentence(conditionNodeOf(child) as ConditionNode, format, t);

describe('conditionSentence', () => {
	it('says a rule with its operator as words', () => {
		expect(sentence(rule('a', '=', 'b'))).toBe('equal(a, b)');
		expect(sentence(rule('a', 'IsEmpty'))).toBe('isEmpty(a, …)');
	});

	it('joins rules by words and brackets nested groups', () => {
		expect(sentence(group('&&', [rule('a', '>', '1'), group('||', [rule('b', 'IsNull'), rule('c', 'Contains', 'x')])])))
			.toBe('greaterThan(a, 1) and (isNull(b, …) or contains(c, x))');
	});

	it('negates a group as a whole', () => {
		expect(sentence(group('&&', [rule('a', '=', '1'), rule('b', '=', '2')], true)))
			.toBe('not(equal(a, 1) and equal(b, 2))');
	});

	it('falls back to the operator itself when it has no phrase', () => {
		expect(sentence(rule('a', 'for'))).toBe('a for');
	});
});

const step = (id: string, kind: ViewStepKind, depth: number): ViewStep => ({
	id, kind, depth, node: { id } as unknown as WorkflowNodeModel, label: id, order: 0, branch: null,
	verb: null, url: null, condition: null, comment: null,
});

describe('ifBranchSteps', () => {
	it('reads the true branch and the step after the If from the real execution order', () => {
		const node = (id: string, type: string, subtitle = id) =>
			({ id, type, position: { x: 0, y: 0 }, data: { title: id, kind: type, subtitle } }) as unknown as WorkflowNodeModel;
		const edge = (source: string, target: string, sourceHandle?: string) =>
			({ id: `${source}-${target}`, source, target, sourceHandle }) as unknown as WorkflowEdgeModel;
		const steps = buildViewSteps(
			[node('start-1', 'start'), node('read', 'connector'), node('if', 'if'), node('create', 'connector'),
				node('update', 'connector')],
			[edge('start-1', 'read'), edge('read', 'if'), edge('if', 'create', 'true'), edge('if', 'update', 'false')]);
		const branches = ifBranchSteps(steps, 'if');
		expect([branches.onTrue?.id, branches.next?.id]).toEqual(['create', 'update']);
	});

	it('has no next step when the If ends the branch it is in', () => {
		const steps = [step('loop', 'loop', 0), step('if', 'if', 1), step('a', 'method', 2), step('after', 'method', 0)];
		expect(ifBranchSteps(steps, 'if')).toEqual({ onTrue: steps[2], next: null });
	});

	it('has no true step for an empty branch', () => {
		const steps = [step('if', 'if', 0), step('b', 'method', 0)];
		expect(ifBranchSteps(steps, 'if')).toEqual({ onTrue: null, next: steps[1] });
	});
});

describe('ifReading', () => {
	it('names the steps, operators by their kind', () => {
		expect(ifReading('c', { onTrue: step('create', 'method', 1), next: step('loop', 'loop', 0) }, t))
			.toBe('if(c, onTrue(create), otherwise(loopStep))');
		expect(ifReading('c', { onTrue: null, next: null }, t)).toBe('if(c, onTrueEmpty, otherwiseSkip)');
	});
});
