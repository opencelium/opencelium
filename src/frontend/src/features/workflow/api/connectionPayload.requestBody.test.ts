import { describe, expect, it } from 'vitest';
import type { WorkflowNodeModel } from '../types/workflow.types';
import { buildConnectionPayload } from './connectionPayload';
import { buildMethodPayload } from './connectionPayload.methods';
import { mapConnectionToWorkflowState } from './connectionMapper';

// The backend sends no request body exactly when the stored body's fields are null, and `{}`
// when they are an empty object, so the two must survive a load and a save as they are.

const rawMethod = (nodeId: string, index: string, name: string, color: string, method: string, body: unknown) => ({
	nodeId, index, name, color, label: null, methodType: 'CONNECTOR', dataAggregator: null,
	request: { endpoint: '{url}/items', method, header: {}, body },
	response: {
		name: 'response',
		success: { status: '200', header: {}, body: { type: 'object', format: 'json', data: 'raw', fields: {} } },
		fail: { status: '500', header: {}, body: { type: 'object', format: 'json', data: 'raw', fields: {} } },
	},
	connector: { connectorId: 4, title: 'Billing', invoker: 'azure' },
});

const jsonBody = (fields: unknown) => ({ type: 'object', format: 'json', data: 'raw', fields });

const stored = {
	connectionId: 1, title: 'bodies', description: '',
	fromConnector: {
		connectorId: -1, title: 'DEFAULT',
		methods: [
			rawMethod('n-none', '0', 'NoFields', '#FFCFB5', 'GET', jsonBody(null)),
			rawMethod('n-missing', '1', 'NoBody', '#C77E7E', 'GET', null),
			rawMethod('n-empty', '2', 'EmptyObject', '#6477AB', 'GET', jsonBody({})),
			rawMethod('n-fields', '3', 'Fields', '#9EC798', 'POST', jsonBody({ name: 'x' })),
		],
		operators: [],
	},
	toConnector: null, fieldBinding: [], ui: {},
};

const fieldsOfBody = (body: unknown) => (body as { fields?: unknown } | null)?.fields;

const bodyOf = (nodes: WorkflowNodeModel[], name: string) =>
	nodes.find((node) => (node.data.methodConfig as { name?: string } | undefined)?.name === name)?.data.methodConfig?.body;

describe('request body through load and save', () => {
	const loaded = mapConnectionToWorkflowState(stored);

	it('loads a stored body without fields, and a missing body, as no body', () => {
		expect(bodyOf(loaded.nodes, 'NoFields')).toBeNull();
		expect(bodyOf(loaded.nodes, 'NoBody')).toBeNull();
		expect(bodyOf(loaded.nodes, 'EmptyObject')).toEqual({});
		expect(bodyOf(loaded.nodes, 'Fields')).toEqual({ name: 'x' });
	});

	it('saves no body as null fields and keeps an empty object as {}', () => {
		const saved = buildConnectionPayload({ title: 'bodies', description: '', nodes: loaded.nodes, edges: loaded.edges,
			fieldBindings: [] });
		const fieldsOf = (name: string) =>
			fieldsOfBody(saved.fromConnector.methods.find((method: { name: string }) => method.name === name)?.request.body);
		expect(fieldsOf('NoFields')).toBeNull();
		expect(fieldsOf('NoBody')).toBeNull();
		expect(fieldsOf('EmptyObject')).toEqual({});
		expect(fieldsOf('Fields')).toEqual({ name: 'x' });

		const reloaded = mapConnectionToWorkflowState({ ...stored, fromConnector: saved.fromConnector });
		expect(bodyOf(reloaded.nodes, 'NoFields')).toBeNull();
		expect(bodyOf(reloaded.nodes, 'EmptyObject')).toEqual({});
	});

	it('sends no body from a step whose config says so, and {} from one that never set a body', () => {
		const node = (methodConfig: Record<string, unknown>) => ({
			id: 'm', type: 'system', position: { x: 0, y: 0 },
			data: { title: 'HTTP', subtitle: 'Call', kind: 'system', methodConfig },
		}) as unknown as WorkflowNodeModel;
		const sentFields = (methodConfig: Record<string, unknown>) =>
			fieldsOfBody(buildMethodPayload(node(methodConfig), '0', 0, '#aaaaaa').request.body);
		expect(sentFields({ method: 'GET', url: 'https://x.test', body: null })).toBeNull();
		expect(sentFields({ method: 'GET', url: 'https://x.test' })).toEqual({});
	});
});
