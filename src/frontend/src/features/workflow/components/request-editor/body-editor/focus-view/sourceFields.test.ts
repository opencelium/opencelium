import { describe, expect, it } from 'vitest';
import type { Connection, MethodWithId } from '../../../../types/connection';
import { buildFieldPath, buildSourceFields, loopIteratorsByArray, matchesSourceFilter } from './sourceFields';

const connection = (operators: { index: string; type: string; iterator?: string; expression?: string }[]) =>
	({ fromConnector: { method: [], operator: operators } }) as unknown as Connection;
const method = (index: string) => ({ id: 'm', index, color: '#C77E7E' }) as unknown as MethodWithId;
const LOOP = { index: '1', type: 'loop', iterator: 'i', expression: 'for {%#C77E7E.(response).body.$.[*]%}' };
// The iterators of a step inside one loop over `path` of the #C77E7E step.
const insideLoopOver = (path: string) =>
	loopIteratorsByArray(connection([{ ...LOOP, expression: `for {%#C77E7E.(response).body.${path}[*]%}` }]), method('1_0'));

describe('loopIteratorsByArray', () => {
	it('maps the array a surrounding loop walks to its iterator', () => {
		expect([...loopIteratorsByArray(connection([LOOP]), method('1_0')).values()]).toEqual(['i']);
	});

	it('reads a nested array of a loop source, for that step only', () => {
		const iterators = insideLoopOver('$.data');
		expect(buildSourceFields({ data: [{ id: 1 }] }, '#C77E7E', iterators)[0].path).toBe('$.data[i].id');
		expect(buildSourceFields({ data: [{ id: 1 }] }, '#3F8AB4', iterators)[0].path).toBe('$.data[*].id');
	});

	it('ignores loops the step is not inside, sibling indexes included', () => {
		expect(loopIteratorsByArray(connection([LOOP]), method('2')).size).toBe(0);
		expect(loopIteratorsByArray(connection([{ ...LOOP, index: '1_2' }]), method('1_20')).size).toBe(0);
	});
});

describe('buildSourceFields', () => {
	const sample = { total: 2, data: [{ id: 1, name: 'Ann', address: { city: 'Berlin' } }], tags: ['a'], meta: {} };

	it('lists every leaf with its path, example and field link', () => {
		const fields = buildSourceFields(sample, '#C77E7E', new Map());
		expect(fields.map((field) => field.label)).toEqual(
			['total', 'data[*].id', 'data[*].name', 'data[*].address.city', 'tags[*]']);
		expect(fields[2]).toEqual({ path: '$.data[*].name', label: 'data[*].name', example: 'Ann',
			reference: '#C77E7E.(response).body.$.data[*].name' });
	});

	it('reads the current item of an array a surrounding loop walks', () => {
		const fields = buildSourceFields(sample, '#C77E7E', insideLoopOver('$.data'));
		expect(fields[1].reference).toBe('#C77E7E.(response).body.$.data[i].id');
		expect(fields[4].label).toBe('tags[*]');
	});

	it('walks a root array as the pickers write it', () => {
		const fields = buildSourceFields([{ id: 1 }], '#C77E7E', insideLoopOver('$.'));
		expect(fields.map((field) => field.reference)).toEqual(['#C77E7E.(response).body.$.[i].id']);
	});

	it('quotes keys a path cannot hold bare', () => {
		expect(buildSourceFields({ 'first name': 'x' }, '#C77E7E', new Map())[0].path).toBe("$.['first name']");
	});

	it('has nothing for an empty or scalar response', () => {
		expect(buildSourceFields({}, '#C77E7E', new Map())).toEqual([]);
		expect(buildSourceFields(undefined, '#C77E7E', new Map())).toEqual([]);
	});
});

describe('matchesSourceFilter', () => {
	it('finds a field by any part of its path, ignoring case', () => {
		const [field] = buildSourceFields({ address: { City: 'x' } }, '#C77E7E', new Map());
		expect(matchesSourceFilter(field, 'city')).toBe(true);
		expect(matchesSourceFilter(field, 'zip')).toBe(false);
		expect(matchesSourceFilter(field, '')).toBe(true);
	});
});

describe('buildFieldPath', () => {
	it('writes an array item as the iterator of a loop walking it, else as [*]', () => {
		const iterators = new Map([['#c77e7e|$', 'i']]);
		expect(buildFieldPath(['[]', 'name'], '#C77E7E', iterators)).toBe('$.[i].name');
		expect(buildFieldPath(['[]', 'units', '[]', 'id'], '#C77E7E', iterators)).toBe('$.[i].units[*].id');
		expect(buildFieldPath(['first name'], '#C77E7E', new Map())).toBe("$.['first name']");
		expect(buildFieldPath([], '#C77E7E', new Map())).toBe('$');
	});
});
