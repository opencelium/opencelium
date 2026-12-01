import { create } from 'zustand';
import type { XYPosition } from '@xyflow/react';

type ViewPositionsState = {
	/** Where steps were dragged to, per layout; step ids are unique, so workflows don't collide. */
	moved: Record<string, Record<string, XYPosition>>;
	move: (layoutKey: string, positions: Record<string, XYPosition>) => void;
};

/**
 * Kept outside the view canvas, which unmounts when the flow view is shown, so
 * moved steps are where they were left on the way back. Lasts for the session.
 */
export const useViewPositionsStore = create<ViewPositionsState>((set) => ({
	moved: {},
	move: (layoutKey, positions) => set((state) => ({
		moved: { ...state.moved, [layoutKey]: { ...state.moved[layoutKey], ...positions } },
	})),
}));
