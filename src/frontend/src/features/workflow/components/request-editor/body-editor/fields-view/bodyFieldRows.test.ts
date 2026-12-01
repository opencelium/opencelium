import { describe, expect, it } from 'vitest';
import { buildBodyFieldRows, classifyBodyValue, countBodyFieldLinks } from './bodyFieldRows';

describe('classifyBodyValue', () => {
	it.each([
		['cmdb.objects.read', { kind: 'text', text: 'cmdb.objects.read' }],
		['', { kind: 'empty' }],
		['{apikey}', { kind: 'variable', name: '{apikey}' }],
		[42, { kind: 'literal', text: '42' }],
		[[], { kind: 'array', count: 0 }],
		[{ a: 1, b: 2 }, { kind: 'object', count: 2 }],
	])('reads %j', (raw, expected) => {
		expect(classifyBodyValue(raw)).toEqual(expected);
	});

	it('shows step references and globals as references', () => {
		expect(classifyBodyValue('#C77E7E.(response).body.$.[i].id')).toEqual({
			kind: 'references', references: ['#C77E7E.(response).body.$.[i].id'] });
		expect(classifyBodyValue('{{global.url}}').kind).toBe('references');
	});
});

describe('buildBodyFieldRows', () => {
	const body = {
		method: 'cmdb.objects.read',
		params: { filter: { sysid: '#C77E7E.(response).body.$.results[*].public_id', ids: [] }, apikey: '{apikey}' },
		name: '{{global.url}}',
	};

	it('lists parents before children, with the path the JSON editor selects by', () => {
		const rows = buildBodyFieldRows(body);
		expect(rows.map((row) => [[...row.namespace, row.name].join('.'), row.depth])).toEqual([
			['method', 0], ['params', 0], ['params.filter', 1], ['params.filter.sysid', 2],
			['params.filter.ids', 2], ['params.apikey', 1], ['name', 0],
		]);
	});

	it('counts fields that read from a step, not globals', () => {
		expect(countBodyFieldLinks(buildBodyFieldRows(body))).toBe(1);
	});
});
