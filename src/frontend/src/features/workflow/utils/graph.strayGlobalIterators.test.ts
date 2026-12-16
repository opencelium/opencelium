import { describe, expect, it } from 'vitest';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../types/workflow.types';
import { findStrayGlobalIterators } from './graph.iteratorScope';

const method = (id: string, color: string, body: Record<string, string> = {}, url = '') => ({
	id, type: 'connector', position: { x: 0, y: 0 },
	data: { title: 'Method', subtitle: id, kind: 'connector', color, methodConfig: {
		url, headers: {}, queryParams: [], endpointArgs: {}, bodyFormat: 'json', bodyData: 'json', body,
	} },
}) as unknown as WorkflowNodeModel;

const operator = (id: string, type: 'if' | 'loop', expression: string, iterator?: string) => ({
	id, type, position: { x: 0, y: 0 },
	data: { title: type.toUpperCase(), kind: type, conditionConfig: {
		operatorType: type, expression, ...(iterator ? { iterator } : {}),
		tree: { id: 'root', type: 'group', properties: {}, items: [] },
	} },
}) as unknown as WorkflowNodeModel;

const start = { id: 'start-1', type: 'start', position: { x: 0, y: 0 }, data: { title: 'Start', kind: 'start' } } as unknown as WorkflowNodeModel;

const edge = (source: string, target: string, sourceHandle?: string) =>
	({ id: `${source}-${target}`, type: 'workflow-edge', source, target, sourceHandle }) as unknown as WorkflowEdgeModel;

const devices = (path: string) => `{{global.devices${path}}}`;

// start → L(i) → OUT;  L ▼ IN (inside loop i) → J(j) ▼ INNER
const graph = ({ loopSource = devices('.new_devices'), inside = devices('.new_devices[i].hostname'),
	outside = `(${devices('.new_devices[0].hostname')} = 'a')`, inner = devices('.new_devices[i].tags') } = {}) => ({
	nodes: [start, operator('L', 'loop', `for ${loopSource}`, 'i'),
		method('IN', '#6477AB', { host: inside }), operator('J', 'loop', `for ${inner}`, 'j'),
		method('INNER', '#98BEC7', { tag: devices('.new_devices[i].tags[j]') }),
		operator('OUT', 'if', outside)],
	edges: [edge('start-1', 'L'), edge('L', 'IN', 'bottom'), edge('IN', 'J'), edge('J', 'INNER', 'bottom'),
		edge('L', 'OUT', 'right')],
});

const strays = (options?: Parameters<typeof graph>[0], fieldBindings?: unknown[]) => {
	const { nodes, edges } = graph(options);
	return Object.fromEntries(findStrayGlobalIterators(nodes, edges, fieldBindings));
};

describe('findStrayGlobalIterators', () => {
	it('finds nothing when every iterator belongs to a loop around its step', () => {
		expect(strays()).toEqual({});
	});

	it('flags an IF outside any loop that reads [i]', () => {
		expect(strays({ outside: `(${devices('.new_devices[i].hostname')} = 'a')` })).toEqual({ OUT: ['i'] });
	});

	it('flags a loop whose source uses its own iterator', () => {
		expect(strays({ loopSource: devices('.new_devices[i]') })).toEqual({ L: ['i'] });
	});

	it('flags a request inside loop i that reads [j]', () => {
		expect(strays({ inside: devices('.new_devices[j].hostname') })).toEqual({ IN: ['j'] });
	});

	it('lets an inner loop read the iterator of the loop around it', () => {
		expect(strays({ inner: devices('.new_devices[i].tags') })).toEqual({});
	});

	it('never flags a quoted key, an escaped token or a method reference', () => {
		expect(strays({ outside: `(${devices("['j'].url")} = 'a')` })).toEqual({});
		expect(strays({ outside: `('\\${devices('[i]')}' = 'a')` })).toEqual({});
		expect(strays({ outside: "({%#C77E7E.(response).body.$.[i].id%} = 'a')" })).toEqual({});
	});

	it('checks the global args of a transformation on the step', () => {
		const binding = { enhancement: { args: { RESULT_VAR: '#6477AB.(request).body.$.host',
			VAR_0: '#C77E7E.(response).body.$.id', VAR_1: devices('.new_devices[k]') } } };
		expect(strays({}, [binding])).toEqual({ IN: ['k'] });
	});

	it('takes the depth name for a loop without a stored iterator, as the condition dialog does', () => {
		const { nodes, edges } = graph();
		const unnamed = nodes.map((node) => node.id === 'L'
			? { ...node, data: { ...node.data, conditionConfig: { ...node.data.conditionConfig!, iterator: undefined } } }
			: node) as WorkflowNodeModel[];
		expect(Object.fromEntries(findStrayGlobalIterators(unnamed, edges))).toEqual({});
	});
});
