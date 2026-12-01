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

/** Space between a note and the card under it, clear of the toolbar a selected card shows there. */
export const NOTE_GAP = 56;

/**
 * Opens a gap above every step whose note is open, so the note sits between the
 * rows instead of over the card above: that step's row and every row below it
 * move down by the note's height.
 */
export const makeRoomForNotes = (positions: Map<string, ViewPoint>,
	steps: ReadonlyArray<{ id: string; comment: { isCollapsed: boolean; size: { height: number } } | null }>) => {
	const shifts = steps.flatMap((step) => {
		const position = positions.get(step.id);
		return position && step.comment && !step.comment.isCollapsed
			? [{ y: position.y, by: step.comment.size.height + NOTE_GAP }] : [];
	});
	if (!shifts.length) return positions;
	// Rows are found by their y before anything moved, so two notes in one row open one gap.
	const byRow = new Map<number, number>();
	shifts.forEach(({ y, by }) => byRow.set(y, Math.max(byRow.get(y) ?? 0, by)));
	return new Map([...positions].map(([id, point]) => {
		const shift = [...byRow].reduce((sum, [rowY, by]) => point.y >= rowY ? sum + by : sum, 0);
		return [id, shift ? { ...point, y: point.y + shift } : point];
	}));
};
