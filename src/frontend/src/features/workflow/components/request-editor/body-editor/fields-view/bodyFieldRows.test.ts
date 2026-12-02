import { describe, expect, it } from 'vitest';
import { buildBodyFieldRows, canBecomeFieldLink, classifyBodyValue, countBodyFieldLinks,
	keepLinkedRows } from './bodyFieldRows';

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

describe('keepLinkedRows', () => {
	const LINK = '#C77E7E.(response).body.$.id';
	const keys = (source: unknown) => keepLinkedRows(buildBodyFieldRows(source)).map((row) => [...row.namespace, row.name].join('.'));

	it('keeps the links with the objects and arrays they sit in', () => {
		expect(keys({ method: 'read', params: { filter: { sysid: LINK, type: '' }, ids: [] }, items: [{ id: LINK }] }))
			.toEqual(['params', 'params.filter', 'params.filter.sysid', 'items', 'items.0', 'items.0.id']);
	});

	it('does not count a global as a field link', () => {
		expect(keys({ url: '{{global.url}}', name: 'x' })).toEqual([]);
	});
});

describe('canBecomeFieldLink', () => {
	it('offers a link for typed values only', () => {
		const rows = buildBodyFieldRows({ a: 'x', b: '', c: 1, d: '{apikey}', e: {}, f: [], g: '#C77E7E.(response).body.$.id' });
		expect(rows.filter(canBecomeFieldLink).map((row) => row.name)).toEqual(['a', 'b', 'c', 'd']);
	});
});
