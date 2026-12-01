import { describe, expect, it } from 'vitest';
import type { WorkflowEdgeModel, WorkflowNodeData, WorkflowNodeModel } from '../../types/workflow.types';
import { CUSTOM_VIEW_PRESETS, matchCustomViewPreset } from '../customViewPresets';
import { diffWorkflowVersions } from './versionDiff';
import { rankLayout, swimlaneLayout } from './viewLayout';
import { buildViewSteps } from './viewSteps';

const node = (id: string, type: WorkflowNodeData['kind'], x: number, y: number,
	data: Partial<WorkflowNodeData> = {}) => ({
	id, type, position: { x, y }, data: { title: id, kind: type, ...data },
}) as unknown as WorkflowNodeModel;

const edge = (source: string, target: string, sourceHandle?: string, targetHandle?: string) => ({
	id: `${source}-${target}`, type: 'workflow-edge', source, target, sourceHandle, targetHandle,
}) as unknown as WorkflowEdgeModel;

// start → get → loop ┬→ after
//                    └ (body) read → if ┬→ (continue) update
//                                        └ (true) create
const graph = () => {
	const nodes = [
		node('start-1', 'start', 0, 0),
		node('get', 'connector', 165, 0, { subtitle: 'GetObjects', methodConfig: { url: '/objects', method: 'GET' } as never }),
		node('loop', 'loop', 330, 0, { conditionConfig: { operatorType: 'loop', expression: 'items', iterator: 'i' } as never }),
		node('after', 'system', 495, 0, { labelEdited: true, subtitle: 'Notify' }),
		node('read', 'connector', 330, 128, { subtitle: 'read' }),
		node('if', 'if', 495, 128, { conditionConfig: { operatorType: 'if', expression: 'a = b' } as never }),
		node('update', 'connector', 660, 128, { subtitle: 'update' }),
		node('create', 'connector', 495, 256, { subtitle: 'create' }),
		node('note', 'comment', 165, -80, { comment: { text: 'Check prefix', anchorNodeId: 'get', offset: { x: 0, y: 0 } } }),
	];
	const edges = [
		edge('start-1', 'get'), edge('get', 'loop'), edge('loop', 'after', 'right', 'left'),
		edge('loop', 'read', 'bottom', 'top'), edge('read', 'if'),
		edge('if', 'update', 'false', 'left'), edge('if', 'create', 'true', 'top'),
	];
	return { nodes, edges };
};

describe('buildViewSteps', () => {
	it('orders steps as they execute, with operator depth and branches', () => {
		const { nodes, edges } = graph();
		const steps = buildViewSteps(nodes, edges);

		expect(steps.map((step) => step.id)).toEqual(['start-1', 'get', 'loop', 'read', 'if', 'create', 'update', 'after']);
		expect(steps.map((step) => step.depth)).toEqual([0, 0, 0, 1, 1, 2, 1, 0]);
		expect(steps.find((step) => step.id === 'read')?.branch).toBe('loop');
		expect(steps.find((step) => step.id === 'create')?.branch).toBe('true');
		expect(steps.find((step) => step.id === 'update')?.branch).toBe('continue');
	});

	it('carries what each view shows without opening the step', () => {
		const { nodes, edges } = graph();
		const byId = new Map(buildViewSteps(nodes, edges).map((step) => [step.id, step]));

		expect(byId.get('get')).toMatchObject({ kind: 'method', label: 'GetObjects', verb: 'GET', url: '/objects',
			comment: { nodeId: 'note', text: 'Check prefix', isCollapsed: false } });
		expect(byId.get('loop')).toMatchObject({ kind: 'loop', label: '', condition: 'i · items' });
		expect(byId.get('if')?.condition).toBe('a = b');
		expect(byId.get('after')?.label).toBe('Notify');
		expect(byId.has('note')).toBe(false);
	});

	it('keeps steps the walk cannot reach instead of hiding them', () => {
		const { nodes, edges } = graph();
		const steps = buildViewSteps([...nodes, node('orphan', 'connector', 900, 500)], edges);
		expect(steps.at(-1)?.id).toBe('orphan');
	});
});

describe('rankLayout', () => {
	it('stretches the grid but keeps hand-nudged nodes in their column and row', () => {
		const positions = new Map([['a', { x: 0, y: 0 }], ['b', { x: 170, y: 12 }], ['c', { x: 165, y: 130 }]]);
		const result = rankLayout(positions, { column: 300, row: 200 });

		expect(result.get('a')).toEqual({ x: 0, y: 0 });
		expect(result.get('b')).toEqual({ x: 300, y: 0 });
		expect(result.get('c')).toEqual({ x: 300, y: 200 });
	});

	it('swaps the axes for the vertical direction', () => {
		const positions = new Map([['a', { x: 0, y: 0 }], ['b', { x: 165, y: 0 }]]);
		expect(rankLayout(positions, { column: 300, row: 200 }, 'vertical').get('b')).toEqual({ x: 0, y: 200 });
	});
});

describe('swimlaneLayout', () => {
	it('opens one lane per system in the order the run reaches it', () => {
		const layout = swimlaneLayout([
			{ id: 's', order: 0, laneKey: 'start' }, { id: 'a', order: 1, laneKey: 'crm' },
			{ id: 'b', order: 2, laneKey: 'cmdb' }, { id: 'c', order: 3, laneKey: 'crm' },
		], { column: 100, row: 50 });

		expect(layout.lanes).toEqual([{ key: 'start', index: 0 }, { key: 'crm', index: 1 }, { key: 'cmdb', index: 2 }]);
		expect(layout.positions.get('c')).toEqual({ x: 300, y: 50 });
	});
});

describe('diffWorkflowVersions', () => {
	it('reports added, changed and removed steps by their persisted id', () => {
		const { nodes } = graph();
		const base = nodes.filter((item) => item.id !== 'create')
			.map((item) => item.id === 'get'
				? node('get', 'connector', 0, 0, { subtitle: 'GetObjects', methodConfig: { url: '/old', method: 'GET' } as never })
				: item);
		const current = nodes.filter((item) => item.id !== 'update');

		const diff = diffWorkflowVersions(current, base);

		expect(Object.fromEntries(diff.statusById)).toEqual({ create: 'added', get: 'changed', update: 'removed' });
		expect(diff.removed.map((item) => item.id)).toEqual(['update']);
	});

	it('ignores what is not behaviour: position, hydrated responses, key order, empty parts', () => {
		const config = { url: '/x', method: 'GET', headers: { a: '1', b: '2' } };
		const base = [node('m', 'connector', 0, 0, { methodConfig: { ...config, endpointArgs: undefined } as never })];
		const current = [{ ...node('m', 'connector', 400, 300, { methodConfig: {
			method: 'GET', headers: { b: '2', a: '1' }, url: '/x', endpointArgs: {}, response: { success: {} },
		} as never }), selected: true } as WorkflowNodeModel];

		expect(diffWorkflowVersions(current, base).statusById.size).toBe(0);
	});
});

describe('matchCustomViewPreset', () => {
	it('names the preset a config still matches and none once edited', () => {
		expect(matchCustomViewPreset(CUSTOM_VIEW_PRESETS.review)).toBe('review');
		expect(matchCustomViewPreset({ ...CUSTOM_VIEW_PRESETS.review, density: 'compact' })).toBeNull();
	});
});
