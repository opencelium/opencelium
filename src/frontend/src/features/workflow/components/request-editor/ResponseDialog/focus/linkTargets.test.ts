import { describe, expect, it } from 'vitest';
import type { Connection, MethodWithId } from '../../../../types/connection';
import { linkReference, writeFieldLink, type LinkTargetStep } from './linkTargets';

const REFERENCE = '#c77e7e.(response).body.$.[i].name';

const target = (body: Record<string, unknown>, header: Record<string, unknown> = {}) => ({
	id: 'add', index: '1_0', color: '#3f8ab4', name: 'AddUser',
	request: { endpoint: '{url}/user', method: 'POST', header, body: { type: 'object', format: 'json', fields: body } },
	response: {},
}) as unknown as MethodWithId;

const connectionWith = (method: MethodWithId, fieldBindings: unknown[] = []) =>
	({ fromConnector: { method: [method], operator: [] }, toConnector: { method: [], operator: [] },
		fieldBindings }) as unknown as Connection;

const resultVarsOf = (fieldBindings: { enhancement: { args: Record<string, string> } }[]) =>
	fieldBindings.map(({ enhancement }) => [enhancement.args.RESULT_VAR, enhancement.args.VAR_0]);

describe('writeFieldLink', () => {
	it('links an empty or typed body field and adds its field binding', () => {
		const result = writeFieldLink(connectionWith(target({ name: '', role: 'admin' })), 'add', 'body',
			{ namespace: [], name: 'role' }, REFERENCE);
		expect(result?.config.body).toEqual({ name: '', role: REFERENCE });
		expect(resultVarsOf(result?.fieldBindings as never)).toEqual([
			['#3f8ab4.(request).body.$.role', REFERENCE],
		]);
	});

	it('adds to the links a field already has', () => {
		const other = '#aabbcc.(response).body.$.id';
		const result = writeFieldLink(connectionWith(target({ id: other })), 'add', 'body',
			{ namespace: [], name: 'id' }, REFERENCE);
		expect(result?.config.body).toEqual({ id: `${other};${REFERENCE}` });
	});

	it('links a nested field and a header', () => {
		const nested = writeFieldLink(connectionWith(target({ user: { name: '' } })), 'add', 'body',
			{ namespace: ['user'], name: 'name' }, REFERENCE);
		expect(nested?.config.body).toEqual({ user: { name: REFERENCE } });
		const header = writeFieldLink(connectionWith(target({}, { Authorization: '' })), 'add', 'header',
			{ namespace: [], name: 'Authorization' }, REFERENCE);
		expect(header?.config.headers).toEqual(expect.anything());
		expect(resultVarsOf(header?.fieldBindings as never)[0][0]).toBe('#3f8ab4.(request).header.$.Authorization');
	});

	it('leaves the other steps\' field bindings alone', () => {
		const kept = { enhancement: { enhanceId: 'x', args: { RESULT_VAR: '#999999.(request).body.$.a', VAR_0: REFERENCE } } };
		const result = writeFieldLink(connectionWith(target({ role: '' }), [kept]), 'add', 'body',
			{ namespace: [], name: 'role' }, REFERENCE);
		expect(result?.fieldBindings).toContainEqual(kept);
	});

	it('returns nothing for a step that is not there', () => {
		expect(writeFieldLink(connectionWith(target({})), 'gone', 'body', { namespace: [], name: 'a' }, REFERENCE)).toBeNull();
	});
});

describe('linkReference', () => {
	it('reads an array through the loop around the target, or as a whole list outside it', () => {
		const inLoop = { iterators: new Map([['#c77e7e|$', 'i']]) } as LinkTargetStep;
		const outside = { iterators: new Map() } as LinkTargetStep;
		expect(linkReference('#c77e7e', ['[]', 'name'], inLoop)).toBe('#c77e7e.(response).body.$.[i].name');
		expect(linkReference('#c77e7e', ['[]', 'name'], outside)).toBe('#c77e7e.(response).body.$.[*].name');
	});
});
