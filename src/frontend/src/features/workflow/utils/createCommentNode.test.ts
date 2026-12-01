import { describe, expect, it } from 'vitest';
import type { WorkflowNodeModel } from '../types/workflow.types';
import { createCommentNode } from './createCommentNode';

const node = (id: string, x: number, y: number, width?: number) => ({
	id, type: 'connector', position: { x, y }, data: { title: id },
	...(width ? { measured: { width, height: width } } : {}),
}) as unknown as WorkflowNodeModel;

describe('createCommentNode', () => {
	it('centres the note directly above the step toolbar', () => {
		const note = createCommentNode([node('a', 100, 300, 100)], 'a');
		// 220 × 120 note, 44px toolbar, 8px gap.
		expect(note?.position).toEqual({ x: 40, y: 128 });
		expect(note?.data.comment?.offset).toEqual({ x: -60, y: -172 });
	});

	it('stays above its step when another node is in the way', () => {
		const note = createCommentNode([node('above', 100, 160, 100), node('a', 100, 300, 100)], 'a');
		expect(note?.position.y).toBe(128);
	});

	it('assumes an icon-sized step before it is measured', () => {
		expect(createCommentNode([node('a', 0, 0)], 'a')?.position.x).toBe(-62);
	});

	it('creates nothing without its step', () => {
		expect(createCommentNode([], 'a')).toBeUndefined();
	});
});
