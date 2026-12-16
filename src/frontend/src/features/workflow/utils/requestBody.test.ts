import { describe, expect, it } from 'vitest';
import type { InvokerOperation } from '@entities/invoker/model/types';
import { defaultRequestBody, readConfigBody, sendsRequestBody, toConfigBody } from './requestBody';
import { createEmptyMethodConfig, createMethodConfigFromOperation, ensureMethodConfig } from './requestConfig';
import { applyRequestEdits } from '../request-playground/model/requestEdits';
import { hasBodyContent } from '../components/request-editor/body-editor/RequestBodyMode/requestBodyContent';

const operation = (method: string, body: unknown) => ({
	name: 'billingPeriods',
	type: '',
	request: { endpoint: '{url}/billingPeriods', method, header: {}, body },
	response: { name: 'response', success: { status: '200', header: {}, body: null }, fail: { status: '400', header: {}, body: null } },
}) as unknown as InvokerOperation;

describe('request body rules', () => {
	it('reads null fields and a missing body as no body', () => {
		expect(toConfigBody(null)).toBeNull();
		expect(toConfigBody(undefined)).toBeNull();
		expect(toConfigBody({ fields: null })).toBeNull();
		expect(toConfigBody({ fields: {} })).toEqual({});
		expect(sendsRequestBody(null)).toBe(false);
		expect(sendsRequestBody({})).toBe(true);
	});

	it('sends {} from a config that never set a body, as before', () => {
		expect(readConfigBody(undefined)).toEqual({});
		expect(readConfigBody({})).toEqual({});
		expect(readConfigBody({ body: null })).toBeNull();
		expect(ensureMethodConfig({ url: 'https://x.test' }).body).toEqual({});
		expect(ensureMethodConfig({ url: 'https://x.test', body: null }).body).toBeNull();
	});

	it('gives a new GET or HEAD without a defined body no body, and other methods {}', () => {
		expect(defaultRequestBody('GET', undefined)).toBeNull();
		expect(defaultRequestBody('head', null)).toBeNull();
		expect(defaultRequestBody(undefined, undefined)).toBeNull();
		expect(defaultRequestBody('POST', undefined)).toEqual({});
		expect(defaultRequestBody('DELETE', null)).toEqual({});
		expect(defaultRequestBody('GET', { filter: '' })).toEqual({ filter: '' });
	});

	it('creates new steps with those defaults', () => {
		expect(createEmptyMethodConfig().body).toBeNull();
		expect(createMethodConfigFromOperation(operation('GET', null)).body).toBeNull();
		expect(createMethodConfigFromOperation(operation('GET', { data: 'raw', format: 'json', type: 'object', fields: null })).body)
			.toBeNull();
		expect(createMethodConfigFromOperation(operation('POST', null)).body).toEqual({});
		expect(createMethodConfigFromOperation(operation('POST', { data: 'raw', format: 'json', type: 'object', fields: { a: '' } }))
			.body).toEqual({ a: '' });
	});

	it('lets a playground test remove or add the body', () => {
		const config = { ...createEmptyMethodConfig(), body: { a: '1' } };
		expect(applyRequestEdits(config, { body: null }).body).toBeNull();
		expect(applyRequestEdits({ ...config, body: null }, { body: {} }).body).toEqual({});
		expect(applyRequestEdits(config, {}).body).toEqual({ a: '1' });
	});

	it('asks before removing only a body that has content', () => {
		expect(hasBodyContent(null)).toBe(false);
		expect(hasBodyContent({})).toBe(false);
		expect(hasBodyContent([])).toBe(false);
		expect(hasBodyContent({ a: '' })).toBe(true);
		expect(hasBodyContent([{}])).toBe(true);
	});
});
