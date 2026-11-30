import { create } from 'zustand';
import { z } from 'zod';
import { CUSTOM_VIEW_PRESETS } from './customViewPresets';
import type { CustomViewConfig, WorkflowViewMode } from './workflowView.types';

const STORAGE_KEY = 'opencelium:workflow-view';

/** 'data' is not stored: it is the binding lens, whose open state the page owns. */
type StoredViewMode = Exclude<WorkflowViewMode, 'data'>;

const storedSchema = z.object({
	mode: z.enum(['flow', 'detail', 'list', 'swimlanes', 'versions', 'custom']),
	custom: z.object({
		shape: z.enum(['circle', 'pill', 'card']),
		content: z.object({ logo: z.boolean(), verb: z.boolean(), url: z.boolean(),
			links: z.boolean(), comments: z.boolean() }),
		coloring: z.enum(['system', 'status', 'none']),
		density: z.enum(['compact', 'normal']),
		direction: z.enum(['horizontal', 'vertical']),
		edges: z.enum(['flow', 'flow-and-links', 'links']),
	}),
});

type StoredView = z.infer<typeof storedSchema>;

const DEFAULTS: StoredView = { mode: 'flow', custom: CUSTOM_VIEW_PRESETS.standard };

// A per-viewer convenience only: storage can be missing or throw (private
// windows, blocked site data), and the editor must open in the flow view then.
const readStored = (): StoredView => {
	try {
		const raw = localStorage.getItem(STORAGE_KEY);
		if (!raw) return DEFAULTS;
		const parsed = storedSchema.safeParse(JSON.parse(raw));
		return parsed.success ? parsed.data : DEFAULTS;
	} catch {
		return DEFAULTS;
	}
};

const writeStored = (value: StoredView) => {
	try {
		localStorage.setItem(STORAGE_KEY, JSON.stringify(value));
	} catch {
		// Not persisting is acceptable; the choice still holds for this session.
	}
};

type WorkflowViewState = StoredView & {
	setMode: (mode: StoredViewMode) => void;
	setCustom: (custom: CustomViewConfig) => void;
};

export const useWorkflowViewStore = create<WorkflowViewState>((set, get) => ({
	...readStored(),
	setMode: (mode) => {
		set({ mode });
		writeStored({ mode, custom: get().custom });
	},
	setCustom: (custom) => {
		set({ custom });
		writeStored({ mode: get().mode, custom });
	},
}));
