import { useCallback, useState, type DragEvent } from 'react';
import type { DropTarget } from '../../utils/graph.dragDrop.types';
import type { ViewStep } from '../model/viewSteps';
import { allowedDropCandidates, carriedStepIds, pickDropCandidate, type StepDropCandidate } from './stepListDrop';

/** The indentation of one nesting level in the step column, in px. */
export const STEP_INDENT = 20;

type Params = {
	/** The rows as shown, which must be the steps in execution order: no sorting, no search. */
	steps: ViewStep[];
	onMove: (sourceId: string, target: DropTarget) => void;
};

type ListDrop = { candidate: StepDropCandidate; top: number; left: number };

const isSameDrop = (left: ListDrop | null, right: ListDrop | null) =>
	left?.top === right?.top && left?.left === right?.left;

/**
 * Dragging a step to another place in the list. The row half under the pointer
 * picks the gap; where several operators end at that gap, how far right the
 * pointer is picks the depth, as the indentation shows it.
 */
export const useStepListReorder = ({ steps, onMove }: Params) => {
	const [sourceId, setSourceId] = useState<string | null>(null);
	const [drop, setDrop] = useState<ListDrop | null>(null);
	// Stable, so the list's columns, which hold the handles, aren't rebuilt by every drag-over.
	const end = useCallback(() => {
		setSourceId(null);
		setDrop(null);
	}, []);
	const startDrag = useCallback((stepId: string, event: DragEvent<HTMLElement>) => {
		event.dataTransfer.effectAllowed = 'move';
		// Firefox refuses to start a drag without any payload.
		event.dataTransfer.setData('text/plain', '');
		const row = event.currentTarget.closest('tr');
		if (row) event.dataTransfer.setDragImage(row, 12, row.getBoundingClientRect().height / 2);
		setSourceId(stepId);
	}, []);

	const locate = (event: DragEvent<HTMLElement>): ListDrop | null => {
		const row = (event.target as HTMLElement).closest('tr');
		const cell = row?.querySelector<HTMLElement>('[data-step-id]');
		const index = steps.findIndex((step) => step.id === cell?.dataset.stepId);
		if (!sourceId || !row || !cell || index < 0) return null;
		const rowBox = row.getBoundingClientRect();
		const isUpperHalf = event.clientY < rowBox.top + rowBox.height / 2;
		const cellLeft = cell.getBoundingClientRect().left;
		const candidate = pickDropCandidate(allowedDropCandidates(steps, sourceId, isUpperHalf ? index - 1 : index),
			Math.floor((event.clientX - cellLeft) / STEP_INDENT));
		if (!candidate) return null;
		const container = event.currentTarget;
		const box = container.getBoundingClientRect();
		return { candidate,
			top: (isUpperHalf ? rowBox.top : rowBox.bottom) - box.top + container.scrollTop,
			left: cellLeft - box.left + container.scrollLeft + candidate.depth * STEP_INDENT };
	};

	return {
		/** The rows moving along with the dragged one, shown dimmed. */
		draggedIds: sourceId ? carriedStepIds(steps, sourceId) : null,
		/** Where the drop line goes, in the container's scrolled coordinates. */
		dropLine: drop && { top: drop.top, left: drop.left },
		startDrag,
		endDrag: end,
		containerProps: {
			onDragOver: (event: DragEvent<HTMLElement>) => {
				if (!sourceId) return;
				const next = locate(event);
				if (next) {
					event.preventDefault();
					event.dataTransfer.dropEffect = 'move';
				}
				setDrop((current) => isSameDrop(current, next) ? current : next);
			},
			onDragLeave: (event: DragEvent<HTMLElement>) => {
				if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setDrop(null);
			},
			onDrop: (event: DragEvent<HTMLElement>) => {
				event.preventDefault();
				if (sourceId && drop) onMove(sourceId, drop.candidate.target);
				end();
			},
		},
	};
};
