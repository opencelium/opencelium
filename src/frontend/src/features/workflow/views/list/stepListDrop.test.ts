import { describe, expect, it } from 'vitest';
import type { WorkflowNodeModel } from '../../types/workflow.types';
import type { ViewStep, ViewStepKind } from '../model/viewSteps';
import { allowedDropCandidates, carriedStepIds, dropCandidatesAfter, pickDropCandidate } from './stepListDrop';

const step = (id: string, kind: ViewStepKind, depth: number): ViewStep => ({
	id, kind, depth, node: { id } as unknown as WorkflowNodeModel, label: id, order: 0, branch: null,
	verb: null, url: null, condition: null, comment: null,
});

// start · A · IF { B · LOOP { C } } · D · E (an empty loop)
const steps = [step('start', 'start', 0), step('A', 'method', 0), step('IF', 'if', 0), step('B', 'method', 1),
	step('LOOP', 'loop', 1), step('C', 'method', 2), step('D', 'method', 0), step('E', 'loop', 0)];

const after = (nodeId: string, depth: number) => ({ target: { nodeId, direction: 'right' }, depth });
const inside = (nodeId: string, depth: number) => ({ target: { nodeId, direction: 'bottom' }, depth });

describe('dropCandidatesAfter', () => {
	it('puts a step after a method or the start', () => {
		expect(dropCandidatesAfter(steps, 0)).toEqual([after('start', 0)]);
		expect(dropCandidatesAfter(steps, 1)).toEqual([after('A', 0)]);
		expect(dropCandidatesAfter(steps, 3)).toEqual([after('B', 1)]);
	});

	it('puts a step first inside an operator below it', () => {
		expect(dropCandidatesAfter(steps, 2)).toEqual([inside('IF', 1)]);
		expect(dropCandidatesAfter(steps, 4)).toEqual([inside('LOOP', 2)]);
	});

	it('offers after every operator whose steps end at the gap, innermost first', () => {
		expect(dropCandidatesAfter(steps, 5)).toEqual([after('C', 2), after('LOOP', 1), after('IF', 0)]);
	});

	it('offers inside and after an empty operator', () => {
		expect(dropCandidatesAfter(steps, 7)).toEqual([inside('E', 1), after('E', 0)]);
	});
});

describe('allowedDropCandidates', () => {
	it('carries an operator with its steps', () => {
		expect([...carriedStepIds(steps, 'IF')]).toEqual(['IF', 'B', 'LOOP', 'C']);
		expect([...carriedStepIds(steps, 'D')]).toEqual(['D']);
	});

	it('never drops a step into what it carries', () => {
		expect(allowedDropCandidates(steps, 'LOOP', 5)).toEqual([after('IF', 0)]);
		expect(allowedDropCandidates(steps, 'IF', 3)).toEqual([]);
	});

	it('skips the place the step already has', () => {
		expect(allowedDropCandidates(steps, 'B', 2)).toEqual([]);
		expect(allowedDropCandidates(steps, 'D', 5)).toEqual([after('C', 2), after('LOOP', 1)]);
	});
});

describe('pickDropCandidate', () => {
	const candidates = dropCandidatesAfter(steps, 5);

	it('follows the depth the pointer points at', () => {
		expect(pickDropCandidate(candidates, 0)).toEqual(after('IF', 0));
		expect(pickDropCandidate(candidates, 1)).toEqual(after('LOOP', 1));
		expect(pickDropCandidate(candidates, 6)).toEqual(after('C', 2));
	});

	it('finds nothing without candidates', () => {
		expect(pickDropCandidate([], 0)).toBeNull();
	});
});
