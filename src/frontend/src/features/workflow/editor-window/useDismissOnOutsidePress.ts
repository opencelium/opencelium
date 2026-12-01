import { useEffect, useRef, type RefObject } from 'react';

/**
 * Closes a window when the user presses anywhere else in the app, as a context
 * menu does. Listens in the capture phase because the canvas pane stops the
 * press from bubbling. Presses outside the app root are ignored: dropdowns,
 * tooltips and dialogs opened from inside the window are portalled there.
 * A right-click on a step is left alone: it opens that step in the window,
 * which commits and replaces the current one, while a close here would land a
 * frame later (see useMethodConfigDialogState) and shut the new one.
 */
export const useDismissOnOutsidePress = (ref: RefObject<HTMLElement | null>, isActive: boolean,
	onDismiss: (() => void) | undefined) => {
	const onDismissRef = useRef(onDismiss);
	useEffect(() => {
		onDismissRef.current = onDismiss;
	}, [onDismiss]);

	useEffect(() => {
		if (!isActive) return;
		const onPointerDown = (event: PointerEvent) => {
			const target = event.target;
			if (!(target instanceof Node) || ref.current?.contains(target)) return;
			if (!document.getElementById('root')?.contains(target)) return;
			if (event.button === 2 && target instanceof Element && target.closest('.react-flow__node')) return;
			onDismissRef.current?.();
		};
		document.addEventListener('pointerdown', onPointerDown, true);
		return () => document.removeEventListener('pointerdown', onPointerDown, true);
	}, [isActive, ref]);
};
