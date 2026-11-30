import type { ViewDirection } from '../workflowView.types';

export type ViewPoint = { x: number; y: number };
export type ViewSpacing = { column: number; row: number };

// Graph nodes sit on a 165 × 128 grid (graph.constants OFFSETS); anything closer
// than this on an axis is the same column or row, nudged by hand.
const RANK_TOLERANCE = 40;

const rankOf = (values: number[]) => {
	const sorted = [...new Set(values)].sort((a, b) => a - b);
	const ranks = new Map<number, number>();
	let rank = -1;
	let anchor = Number.NEGATIVE_INFINITY;
	sorted.forEach((value) => {
		if (value - anchor > RANK_TOLERANCE) {
			rank += 1;
			anchor = value;
		}
		ranks.set(value, rank);
	});
	return ranks;
};

/**
 * The user's own arrangement, stretched: every distinct column and row of the
 * flow keeps its order but gets the spacing a larger node needs. Ranking rather
 * than scaling keeps a hand-dragged node from landing on top of its neighbour.
 */
export const rankLayout = (
	positions: ReadonlyMap<string, ViewPoint>,
	spacing: ViewSpacing,
	direction: ViewDirection = 'horizontal',
): Map<string, ViewPoint> => {
	const points = [...positions.values()];
	const columns = rankOf(points.map((point) => point.x));
	const rows = rankOf(points.map((point) => point.y));
	const result = new Map<string, ViewPoint>();
	positions.forEach((point, id) => {
		const column = columns.get(point.x) ?? 0;
		const row = rows.get(point.y) ?? 0;
		result.set(id, direction === 'horizontal'
			? { x: column * spacing.column, y: row * spacing.row }
			: { x: row * spacing.column, y: column * spacing.row });
	});
	return result;
};

export type SwimlaneStep = { id: string; order: number; laneKey: string };

export type SwimlaneLayout = {
	positions: Map<string, ViewPoint>;
	lanes: { key: string; index: number }[];
};

/** One band per system, in the order the run first reaches it; one column per step. */
export const swimlaneLayout = (steps: SwimlaneStep[], spacing: ViewSpacing): SwimlaneLayout => {
	const laneIndex = new Map<string, number>();
	steps.forEach((step) => {
		if (!laneIndex.has(step.laneKey)) laneIndex.set(step.laneKey, laneIndex.size);
	});
	const positions = new Map(steps.map((step) => [step.id, {
		x: step.order * spacing.column,
		y: (laneIndex.get(step.laneKey) ?? 0) * spacing.row,
	}]));
	return { positions, lanes: [...laneIndex.entries()].map(([key, index]) => ({ key, index })) };
};
