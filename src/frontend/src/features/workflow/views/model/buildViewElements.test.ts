import { describe, expect, it } from 'vitest';
import type { WorkflowNodeData, WorkflowNodeModel } from '../../types/workflow.types';
import { buildViewElements, type ViewElementsInput } from './buildViewElements';
import type { ViewStepNodeModel } from './viewElements.types';
import { buildViewSteps } from './viewSteps';

const node = (id: string, type: WorkflowNodeData['kind'], data: Partial<WorkflowNodeData> = {}) => ({
	id, type, position: { x: 0, y: 0 }, data: { title: id, kind: type, ...data },
}) as unknown as WorkflowNodeModel;

const inputOf = (nodes: WorkflowNodeModel[], extra: Partial<ViewElementsInput> = {}): ViewElementsInput => {
	const steps = buildViewSteps(nodes, []);
	return {
		steps, positions: new Map(steps.map((step, index) => [step.id, { x: index * 100, y: 0 }])),
		edges: [], removedEdges: [], shapeOf: () => 'card',
		content: { logo: true, verb: true, url: true, links: true, comments: false },
		coloring: 'none', isCompact: false, direction: 'horizontal', isLaneRouting: false, edgeMode: 'flow',
		systemOf: () => ({ key: 'x', label: 'x', color: 'red' }) as never,
		summaryByNodeId: new Map(), pairs: [], diffById: new Map(), selectedIds: new Set(),
		branchLabels: { true: 'true', continue: 'continue' }, hasNotes: false, jointPicking: null, ...extra,
	};
};

describe('buildViewElements jumps', () => {
	const nodes = [node('a', 'connector', { jump: 'c' }), node('b', 'if'), node('c', 'connector')];

	it('draws a method\'s jump to its target', () => {
		expect(buildViewElements(inputOf(nodes)).edges).toEqual([expect.objectContaining({
			id: 'view-jump-a', source: 'a', target: 'c', className: 'workflowViewEdge workflowViewJumpEdge' })]);
	});

	it('marks the source, the possible targets and the refused ones while a jump is drawn', () => {
		const verdicts = new Map([['c', { valid: true as const }], ['b', { valid: false as const, reason: 'not-a-method' as const }]]);
		const { nodes: viewNodes } = buildViewElements(inputOf(nodes, { jointPicking: { sourceId: 'a', verdicts } }));
		const marks = Object.fromEntries((viewNodes as ViewStepNodeModel[]).map((item) => [item.id, item.data.joint]));
		expect(marks).toEqual({ a: { kind: 'source' }, b: { kind: 'invalid', reason: 'not-a-method' }, c: { kind: 'candidate' } });
	});
});
