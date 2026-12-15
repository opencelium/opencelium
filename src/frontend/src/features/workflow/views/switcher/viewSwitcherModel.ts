import type { WorkflowViewMode } from '../workflowView.types';

/** The four layouts the switcher's menu offers; the Custom layout is reached from its footer. */
export type ViewLayout = 'flow' | 'detail' | 'swimlanes' | 'list';

/** What the mode button shows as the layout: one of the four, or the Custom view. */
export type ShownLayout = ViewLayout | 'custom';

export type ViewHighlight = 'data' | 'versions';

export type ViewHighlights = Record<ViewHighlight, boolean>;

export const VIEW_LAYOUTS: readonly ViewLayout[] = ['flow', 'detail', 'swimlanes', 'list'];

export const VIEW_HIGHLIGHTS: readonly ViewHighlight[] = ['data', 'versions'];

export const NO_HIGHLIGHTS: ViewHighlights = { data: false, versions: false };

/**
 * Which highlights each layout can draw. Data flow is the binding lens, drawn on
 * the editable flow canvas only; Versions is the read-only compare view, which
 * lays the steps out as Flow does. Neither exists on the Detail, Swimlanes or
 * Custom canvases, and the step list draws no edges at all.
 */
export const HIGHLIGHT_CAPABILITY: Record<ShownLayout, readonly ViewHighlight[]> = {
	flow: ['data', 'versions'],
	detail: [],
	swimlanes: [],
	list: [],
	custom: [],
};

export type HighlightUnavailableReason = 'notInList' | 'onlyInFlow';

export const isHighlightAllowed = (layout: ShownLayout, highlight: ViewHighlight) =>
	HIGHLIGHT_CAPABILITY[layout].includes(highlight);

export const unavailableReasonOf = (layout: ShownLayout, highlight: ViewHighlight): HighlightUnavailableReason | null => {
	if (isHighlightAllowed(layout, highlight)) return null;
	return layout === 'list' ? 'notInList' : 'onlyInFlow';
};

/** The stored view mode plus the page's lens state, read as a layout and its highlights. */
export const switcherStateOf = (mode: Exclude<WorkflowViewMode, 'data'>, isLensOpen: boolean):
	{ layout: ShownLayout; highlights: ViewHighlights } => {
	if (mode === 'versions') return { layout: 'flow', highlights: { data: false, versions: true } };
	if (mode === 'flow') return { layout: 'flow', highlights: { data: isLensOpen, versions: false } };
	return { layout: mode, highlights: NO_HIGHLIGHTS };
};

/** The highlights that are on and drawn in a layout, in menu order. */
export const activeHighlightsOf = (layout: ShownLayout, highlights: ViewHighlights): ViewHighlight[] =>
	VIEW_HIGHLIGHTS.filter((highlight) => highlights[highlight] && isHighlightAllowed(layout, highlight));

export type SwitcherTarget = { mode: Exclude<WorkflowViewMode, 'data'>; isLensOpen: boolean };

/** The mode and lens state that show a layout with the highlights it can draw. */
export const targetOf = (layout: ShownLayout, highlights: ViewHighlights): SwitcherTarget => {
	const isOn = (highlight: ViewHighlight) => highlights[highlight] && isHighlightAllowed(layout, highlight);
	if (isOn('versions')) return { mode: 'versions', isLensOpen: false };
	if (layout === 'flow') return { mode: 'flow', isLensOpen: isOn('data') };
	return { mode: layout, isLensOpen: false };
};

/**
 * The highlights after one is switched. The lens lives on the flow canvas and the
 * compare view covers it, so they can't be drawn together: one on turns the other off.
 */
export const toggledHighlights = (highlights: ViewHighlights, highlight: ViewHighlight): ViewHighlights =>
	highlights[highlight] ? { ...highlights, [highlight]: false } : { ...NO_HIGHLIGHTS, [highlight]: true };
