import { describe, expect, it } from 'vitest';
import { buildResponseFieldRows } from './responseFieldRows';
import { isSameField, pathSegments, type ResponseUsage } from './responseUsages';

const usage = (field: string, consumerLabel = 'AddUser'): ResponseUsage => ({
	field, consumerNodeId: consumerLabel, consumerLabel, consumerColor: '#aabbcc', target: 'body',
	targetPath: 'role', isScript: false,
});

describe('pathSegments', () => {
	it('reads every array accessor as one item and quoted keys as keys', () => {
		expect(pathSegments('[i].name')).toEqual(['[]', 'name']);
		expect(pathSegments('$.items[0].id')).toEqual(['items', '[]', 'id']);
		expect(pathSegments("data[-1].['first name']")).toEqual(['data', '[]', 'first name']);
		expect(pathSegments('items[*]')).toEqual(['items', '[]']);
	});

	it('drops tail operators, which read the field they follow', () => {
		expect(pathSegments('items.length()')).toEqual(['items']);
		expect(pathSegments('length()')).toEqual([]);
		expect(pathSegments("user['*']~")).toEqual(['user']);
		expect(pathSegments('csv[i]~')).toEqual(['csv']);
	});

	it('reads the whole body as no segments', () => {
		expect(pathSegments('')).toEqual([]);
		expect(pathSegments('$')).toEqual([]);
	});
});

describe('isSameField', () => {
	it('lets * stand for any one key, but not an array item', () => {
		expect(isSameField(['user', 'name'], ['*', 'name'])).toBe(true);
		expect(isSameField(['[]', 'name'], ['*', 'name'])).toBe(false);
		expect(isSameField(['user', 'name'], ['user'])).toBe(false);
	});
});

describe('buildResponseFieldRows', () => {
	const sample = [{ name: 'Ann', role: 'admin', units: [{ id: 1 }], meta: { tag: 'x' } }];

	it('lists the fields under a root array, nested arrays and objects', () => {
		const rows = buildResponseFieldRows(sample, []);
		expect(rows.map((row) => [row.label, row.depth, row.kind, row.example])).toEqual([
			['name', 0, 'value', 'Ann'],
			['role', 0, 'value', 'admin'],
			['units', 0, 'array', ''],
			['id', 1, 'value', '1'],
			['meta', 0, 'object', ''],
			['tag', 1, 'value', 'x'],
		]);
	});

	it('places every way of reading a field on its row', () => {
		const rows = buildResponseFieldRows(sample, [usage('[i].name'), usage('[*].name', 'Other'), usage('[0].units[*]')]);
		expect(rows.find((row) => row.label === 'name')?.usages.map((u) => u.consumerLabel)).toEqual(['AddUser', 'Other']);
		expect(rows.find((row) => row.label === 'units')?.usages).toHaveLength(1);
	});

	it('shows reading the whole body first and unknown paths last', () => {
		const rows = buildResponseFieldRows(sample, [usage('[*]'), usage('[i].email')]);
		expect(rows[0]).toMatchObject({ key: '', label: '$', usages: [expect.objectContaining({ field: '[*]' })] });
		expect(rows[rows.length - 1]).toMatchObject({ label: '[i].email', isMissing: true });
	});

	it('handles a body that is an object, and no sample at all', () => {
		expect(buildResponseFieldRows({ token: 'abc' }, [usage('token')])[0]).toMatchObject({ label: 'token', usages: [expect.anything()] });
		expect(buildResponseFieldRows(undefined, [usage('token')])).toEqual([
			expect.objectContaining({ label: 'token', isMissing: true }),
		]);
	});
});
