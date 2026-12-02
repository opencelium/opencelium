import { create } from 'zustand';

/**
 * Where docked editors render. The host (EditorWindowHost) sits over the canvas
 * and owns the layout; the editor dialogs portal their frame into its slots, so
 * an editor never needs to know where on the page it ends up.
 */
type EditorWindowHostState = {
	mainSlot: HTMLElement | null;
	/** The drawer's right half — the response beside the request being edited. */
	asideSlot: HTMLElement | null;
	/** The step the open editor belongs to; the popover is placed next to it. */
	anchorNodeId: string | null;
	setMainSlot: (element: HTMLElement | null) => void;
	setAsideSlot: (element: HTMLElement | null) => void;
	setAnchorNodeId: (nodeId: string | null) => void;
	/** The response a "Used by" entry was opened from; the opened editor offers the way back while it is set. */
	returnTo: ResponseFieldRef | null;
	/** The response field to select again once the way back has been taken. */
	restoredResponseField: ResponseFieldRef | null;
	setReturnTo: (target: ResponseFieldRef | null) => void;
	setRestoredResponseField: (target: ResponseFieldRef | null) => void;
};

export type ResponseFieldRef = { nodeId: string; fieldKey: string };

export const useEditorWindowHostStore = create<EditorWindowHostState>((set) => ({
	mainSlot: null,
	asideSlot: null,
	anchorNodeId: null,
	setMainSlot: (mainSlot) => set({ mainSlot }),
	setAsideSlot: (asideSlot) => set({ asideSlot }),
	setAnchorNodeId: (anchorNodeId) => set({ anchorNodeId }),
	returnTo: null,
	restoredResponseField: null,
	setReturnTo: (returnTo) => set({ returnTo }),
	setRestoredResponseField: (restoredResponseField) => set({ restoredResponseField }),
}));
