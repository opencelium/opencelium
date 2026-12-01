import type { DropTarget } from '../../utils/graph.dragDrop.types';
import type { ViewStep } from '../model/viewSteps';

/** One place a dragged step can land: the graph target and the list depth it shows at. */
export type StepDropCandidate = { target: DropTarget; depth: number };

const isOperator = (step: ViewStep) => step.kind === 'if' || step.kind === 'loop';

/** The operators row `index` sits in, innermost first; the rows come in execution order with their nesting. */
const ancestorsOf = (steps: ViewStep[], index: number) => {
	const ancestors: ViewStep[] = [];
	let wanted = steps[index].depth - 1;
	for (let at = index - 1; at >= 0 && wanted >= 0; at -= 1) {
		if (steps[at].depth !== wanted) continue;
		if (isOperator(steps[at])) ancestors.push(steps[at]);
		wanted -= 1;
	}
	return ancestors;
};

/**
 * Where a step dropped between row `index` and the next one can land, innermost
 * first. Below an operator it goes first into its steps. Where an operator's
 * steps end, the step can also continue after the operator.
 */
export const dropCandidatesAfter = (steps: ViewStep[], index: number): StepDropCandidate[] => {
	const row = steps[index];
	if (!row) return [];
	const nextDepth = steps[index + 1]?.depth ?? 0;
	const own: StepDropCandidate = isOperator(row)
		? { target: { nodeId: row.id, direction: 'bottom' }, depth: row.depth + 1 }
		: { target: { nodeId: row.id, direction: 'right' }, depth: row.depth };
	const closed = [...(isOperator(row) ? [row] : []), ...ancestorsOf(steps, index)]
		.filter((operator) => nextDepth <= operator.depth)
		.map((operator): StepDropCandidate => ({ target: { nodeId: operator.id, direction: 'right' },
			depth: operator.depth }));
	return [own, ...closed];
};

/** The step and the steps it carries along: an operator moves with everything inside it. */
export const carriedStepIds = (steps: ViewStep[], sourceId: string) => {
	const index = steps.findIndex((step) => step.id === sourceId);
	if (index < 0) return new Set<string>();
	const ids = new Set([sourceId]);
	for (let at = index + 1; at < steps.length && steps[at].depth > steps[index].depth; at += 1) ids.add(steps[at].id);
	return ids;
};

/**
 * The candidates a drag of `sourceId` may use in the gap after row `gapIndex`:
 * never inside the dragged steps, and not the place the step already has.
 */
export const allowedDropCandidates = (steps: ViewStep[], sourceId: string, gapIndex: number) => {
	const sourceIndex = steps.findIndex((step) => step.id === sourceId);
	if (sourceIndex < 0) return [];
	const carried = carriedStepIds(steps, sourceId);
	const isCurrentPlace = (candidate: StepDropCandidate) =>
		gapIndex === sourceIndex - 1 && candidate.depth === steps[sourceIndex].depth;
	return dropCandidatesAfter(steps, gapIndex)
		.filter((candidate) => !carried.has(candidate.target.nodeId) && !isCurrentPlace(candidate));
};

/** The candidate nearest the depth the pointer points at; on a tie the inner one. */
export const pickDropCandidate = (candidates: StepDropCandidate[], depth: number) =>
	candidates.reduce<StepDropCandidate | null>((best, candidate) =>
		!best || Math.abs(candidate.depth - depth) < Math.abs(best.depth - depth) ? candidate : best, null);
