import { create } from 'zustand';
import { z } from 'zod';
import { createShortId } from '@shared/lib/createId';
import { CUSTOM_VIEW_PRESETS } from './customViewPresets';
import { NO_HIGHLIGHTS, type ViewHighlights } from './switcher/viewSwitcherModel';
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
	/**
	 * Bumped when a stored window style can no longer be trusted: before 2 the
	 * popover's "open in inspector" saved its style as the chosen one, so a style
	 * stored then is dropped once and the dialog opens again.
	 */
	windowStyleVersion: z.number().default(1),
});

type StoredView = z.infer<typeof storedSchema>;

const WINDOW_STYLE_VERSION = 2;

const DEFAULTS: StoredView = { mode: 'flow', custom: CUSTOM_VIEW_PRESETS.standard, saved: [], windowStyle: 'modal',
	windowStyleVersion: WINDOW_STYLE_VERSION };

// A per-viewer convenience only: storage can be missing or throw (private
// windows, blocked site data), and the editor must open as it always has then.
const readStored = (): StoredView => {
	try {
		const raw = localStorage.getItem(STORAGE_KEY);
		if (!raw) return DEFAULTS;
		const parsed = storedSchema.safeParse(JSON.parse(raw));
		if (!parsed.success) return DEFAULTS;
		return parsed.data.windowStyleVersion < WINDOW_STYLE_VERSION
			? { ...parsed.data, windowStyle: DEFAULTS.windowStyle, windowStyleVersion: WINDOW_STYLE_VERSION }
			: parsed.data;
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
	/**
	 * A style for the window open right now only: the popover a right-click
	 * opens, or the inspector the popover hands over to. Never stored, and gone
	 * once the window closes, so the chosen style (the dialog by default) is what
	 * a double-click or an editor button opens next.
	 */
	temporaryStyle: EditorWindowStyle | null;
	setTemporaryStyle: (style: EditorWindowStyle | null) => void;
	/**
	 * The view switcher's highlight switches, kept while a layout that can't draw
	 * them is shown so they come back with Flow. Not stored: the lens never was.
	 */
	parkedHighlights: ViewHighlights;
	setParkedHighlights: (highlights: ViewHighlights) => void;
};

const storedOf = ({ mode, custom, saved, windowStyle, windowStyleVersion }: StoredView): StoredView =>
	({ mode, custom, saved, windowStyle, windowStyleVersion });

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
		setWindowStyle: (windowStyle) => {
			set({ temporaryStyle: null });
			update({ windowStyle });
		},
		parkedHighlights: NO_HIGHLIGHTS,
		setParkedHighlights: (parkedHighlights) => set({ parkedHighlights }),
		temporaryStyle: null,
		setTemporaryStyle: (temporaryStyle) => set({ temporaryStyle }),
		focusReturnStyle: 'inspector',
		// Focus mode from a temporary window stays temporary, so it too leaves the chosen style alone.
		enterFocus: () => {
			const { windowStyle, temporaryStyle } = get();
			const current = temporaryStyle ?? windowStyle;
			if (current === 'focus') return;
			const focusReturnStyle = current === 'modal' ? 'inspector' : current;
			if (temporaryStyle) return set({ focusReturnStyle, temporaryStyle: 'focus' });
			set({ focusReturnStyle });
			update({ windowStyle: 'focus' });
		},
		leaveFocus: () => {
			if (get().temporaryStyle) return set({ temporaryStyle: get().focusReturnStyle });
			update({ windowStyle: get().focusReturnStyle });
		},
	};
});

/** The window style in effect: the open window's temporary style, or else the chosen one. */
export const selectWindowStyle = ({ temporaryStyle, windowStyle }:
	Pick<WorkflowViewState, 'temporaryStyle' | 'windowStyle'>): EditorWindowStyle => temporaryStyle ?? windowStyle;
