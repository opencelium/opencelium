import { useEffect, useState, type RefObject } from 'react';

export type PopoverPlacement = { left: number; top: number; side: 'right' | 'left' };

/** Until the popover has been laid out; after that its own width counts (a condition's is wider). */
const DEFAULT_WIDTH = 380;
const GAP = 14;
const MARGIN = 12;
// The page header floats over the top of the canvas.
const TOP_CLEARANCE = 72;

/** The step's element on whatever is showing it — a view, the list, or the flow underneath. */
const findAnchor = (nodeId: string) => {
	const escaped = CSS.escape(nodeId);
	return document.querySelector(`.workflowViewOverlay .react-flow__node[data-id="${escaped}"]`)
		?? document.querySelector(`.workflowViewOverlay [data-step-id="${escaped}"]`)
		?? document.querySelector(`.canvasCard .react-flow__node[data-id="${escaped}"]`);
};

const sameAs = (left: PopoverPlacement | null, right: PopoverPlacement | null) =>
	!!left && !!right && left.side === right.side
	&& Math.abs(left.left - right.left) < 0.5 && Math.abs(left.top - right.top) < 0.5;

/**
 * Keeps the popover beside its step while the canvas pans and zooms. The step
 * moves without any React state changing here, so its position is read every
 * frame — one rect read, and a re-render only when it actually moved.
 */
export const usePopoverPlacement = (hostRef: RefObject<HTMLElement | null>, nodeId: string | null,
	isActive: boolean) => {
	const [placement, setPlacement] = useState<PopoverPlacement | null>(null);

	useEffect(() => {
		if (!isActive || !nodeId) return;
		let frame = 0;
		const place = () => {
			frame = requestAnimationFrame(place);
			const host = hostRef.current?.parentElement;
			const anchor = findAnchor(nodeId);
			if (!host || !anchor) return;
			const area = host.getBoundingClientRect();
			const width = hostRef.current?.offsetWidth || DEFAULT_WIDTH;
			const rect = anchor.getBoundingClientRect();
			const fitsRight = rect.right + GAP + width <= area.right - MARGIN;
			const left = fitsRight ? rect.right - area.left + GAP
				: Math.max(MARGIN, rect.left - area.left - GAP - width);
			const top = Math.max(TOP_CLEARANCE, Math.min(rect.top - area.top - 40, area.height - 360));
			const next: PopoverPlacement = { left, top, side: fitsRight ? 'right' : 'left' };
			setPlacement((current) => sameAs(current, next) ? current : next);
		};
		place();
		return () => cancelAnimationFrame(frame);
	}, [hostRef, isActive, nodeId]);

	return isActive && nodeId ? placement : null;
};
