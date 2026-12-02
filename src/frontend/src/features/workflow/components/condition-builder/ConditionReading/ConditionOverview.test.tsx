import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { MethodWithId } from '../../../types/connection';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../../types/workflow.types';
import type { ConditionChild, ConditionGroup } from '../conditionBuilder.types';
import { ConditionOverview } from './ConditionOverview';

const rule = (id: string, leftField: string, operator: string, rightField = ''): ConditionChild =>
	({ id, type: 'rule', properties: { leftField, operator, rightField } }) as ConditionChild;
const group = (conjunction: '&&' | '||', items: ConditionChild[]): ConditionGroup =>
	({ id: 'root', type: 'group', properties: { conjunction }, items });
const ID = '{%#C77E7E.(response).body.$.[i].id%}';
const methods = [{ color: '#C77E7E', label: 'GetAllUser', name: 'GetAllUser' }] as unknown as MethodWithId[];

const overview = (tree: ConditionGroup, operatorType: 'if' | 'loop') => render(<ConditionOverview tree={tree}
	operatorType={operatorType} iterator='i' nodeId='op' nodes={[] as WorkflowNodeModel[]}
	edges={[] as WorkflowEdgeModel[]} methods={methods} />).container;

const lines = (container: HTMLElement) =>
	[...container.querySelectorAll('.conditionOverviewLines > span')].map((line) => line.textContent);

describe('ConditionOverview', () => {
	it('shows the whole If condition as text, one top-level part per line, with what it does', () => {
		const container = overview(group('&&', [rule('a', ID, '=', '2'),
			group('||', [rule('b', ID, 'IsEmpty'), rule('c', ID, 'Contains', 'x')])]), 'if');
		expect(lines(container)).toHaveLength(2);
		expect(lines(container)[0]).toContain('GetAllUser');
		expect(lines(container)[1]?.startsWith('&& (')).toBe(true);
		expect(container.querySelector('[data-testid="workflow-condition-reading"]')).not.toBeNull();
		expect(container.querySelector('input')).toBeNull();
	});

	it('shows what a loop iterates over, without an If sentence', () => {
		const container = overview(group('&&', [rule('a', ID, 'for')]), 'loop');
		expect(lines(container)).toHaveLength(2);
		expect(lines(container)[0]).toContain('GetAllUser');
		expect(container.querySelector('[data-testid="workflow-condition-reading"]')).toBeNull();
	});

	it('says when there is no condition yet', () => {
		const container = overview(group('&&', [rule('a', '', '=')]), 'if');
		expect(container.querySelector('.conditionOverviewEmpty')).not.toBeNull();
		expect(container.querySelector('[data-testid="workflow-condition-reading"]')).toBeNull();
	});
});
