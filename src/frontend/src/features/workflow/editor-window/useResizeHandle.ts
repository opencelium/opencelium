import { useState, type PointerEvent as ReactPointerEvent } from 'react';

type Params = {
	axis: 'x' | 'y';
	initial: number;
	min: number;
	/** Largest share of the parent the panel may take. */
	maxRatio: number;
};

/**
 * A drag handle on a docked panel's inner edge. The panel is anchored to the
 * opposite edge, so dragging towards the canvas makes it larger.
 */
export const useResizeHandle = ({ axis, initial, min, maxRatio }: Params) => {
	const [size, setSize] = useState(initial);

	const onPointerDown = (event: ReactPointerEvent<HTMLElement>) => {
		const parent = event.currentTarget.parentElement?.parentElement;
		if (!parent) return;
		event.preventDefault();
		const start = axis === 'x' ? event.clientX : event.clientY;
		const startSize = size;
		const limit = (axis === 'x' ? parent.clientWidth : parent.clientHeight) * maxRatio;
		const move = (moveEvent: PointerEvent) => {
			const delta = start - (axis === 'x' ? moveEvent.clientX : moveEvent.clientY);
			setSize(Math.round(Math.min(limit, Math.max(min, startSize + delta))));
		};
		const stop = () => {
			window.removeEventListener('pointermove', move);
			window.removeEventListener('pointerup', stop);
		};
		window.addEventListener('pointermove', move);
		window.addEventListener('pointerup', stop);
	};

	return { size, onPointerDown };
};
