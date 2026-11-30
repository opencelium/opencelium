import { create } from 'zustand';
import { z } from 'zod';
import { createShortId } from '@shared/lib/createId';
import { CUSTOM_VIEW_PRESETS } from './customViewPresets';
import type { CustomViewConfig, EditorWindowStyle, SavedCustomView, WorkflowViewMode } from './workflowView.types';

const STORAGE_KEY = 'opencelium:workflow-view';

/** 'data' is not stored: it is the binding lens, whose open state the page owns. */
type StoredViewMode = Exclude<WorkflowViewMode, 'data'>;

const customSchema = z.object({
	shape: z.enum(['circle', 'pill', 'card']),
	content: z.object({ logo: z.boolean(), verb: z.boolean(), url: z.boolean(),
		links: z.boolean(), comments: z.boolean() }),
	coloring: z.enum(['system', 'status', 'none']),
	density: z.enum(['compact', 'normal']),
	direction: z.enum(['horizontal', 'vertical']),
	edges: z.enum(['flow', 'flow-and-links', 'links']),
});

// Fields added later carry defaults, so what an earlier version stored still parses.
const storedSchema = z.object({
	mode: z.enum(['flow', 'detail', 'list', 'swimlanes', 'versions', 'custom']),
	custom: customSchema,
	saved: z.array(z.object({ id: z.string(), name: z.string(), config: customSchema })).default([]),
	windowStyle: z.enum(['modal', 'inspector', 'drawer', 'popover', 'focus']).default('modal'),
});

type StoredView = z.infer<typeof storedSchema>;

const DEFAULTS: StoredView = { mode: 'flow', custom: CUSTOM_VIEW_PRESETS.standard, saved: [], windowStyle: 'modal' };

// A per-viewer convenience only: storage can be missing or throw (private
// windows, blocked site data), and the editor must open as it always has then.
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
	saveCustom: (name: string) => void;
	removeSaved: (id: string) => void;
	setWindowStyle: (windowStyle: EditorWindowStyle) => void;
	/** The docked style focus mode returns to; not stored, a reload starts docked as chosen. */
	focusReturnStyle: EditorWindowStyle;
	enterFocus: () => void;
	leaveFocus: () => void;
};

const storedOf = ({ mode, custom, saved, windowStyle }: StoredView): StoredView => ({ mode, custom, saved, windowStyle });

export const useWorkflowViewStore = create<WorkflowViewState>((set, get) => {
	const update = (patch: Partial<StoredView>) => {
		set(patch);
		writeStored(storedOf(get()));
	};
	return {
		...readStored(),
		setMode: (mode) => update({ mode }),
		setCustom: (custom) => update({ custom }),
		saveCustom: (name) => {
			const view: SavedCustomView = { id: createShortId(), name, config: get().custom };
			// Saving under a name already taken replaces that view rather than listing it twice.
			update({ saved: [...get().saved.filter((item) => item.name !== name), view] });
		},
		removeSaved: (id) => update({ saved: get().saved.filter((item) => item.id !== id) }),
		setWindowStyle: (windowStyle) => update({ windowStyle }),
		focusReturnStyle: 'inspector',
		enterFocus: () => {
			const { windowStyle } = get();
			if (windowStyle === 'focus') return;
			set({ focusReturnStyle: windowStyle === 'modal' ? 'inspector' : windowStyle });
			update({ windowStyle: 'focus' });
		},
		leaveFocus: () => update({ windowStyle: get().focusReturnStyle }),
	};
});
