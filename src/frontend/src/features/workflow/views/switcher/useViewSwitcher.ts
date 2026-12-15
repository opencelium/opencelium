import { useWorkflowViewStore } from '../workflowViewStore';
import { activeHighlightsOf, isHighlightAllowed, switcherStateOf, targetOf, toggledHighlights,
	type ShownLayout, type ViewHighlight, type ViewHighlights } from './viewSwitcherModel';

type Params = {
	/** The data-flow highlight is the binding lens; its open state belongs to the page. */
	isLensOpen: boolean;
	onToggleLens: () => void;
};

export const useViewSwitcher = ({ isLensOpen, onToggleLens }: Params) => {
	const mode = useWorkflowViewStore((state) => state.mode);
	const setMode = useWorkflowViewStore((state) => state.setMode);
	const parked = useWorkflowViewStore((state) => state.parkedHighlights);
	const setParked = useWorkflowViewStore((state) => state.setParkedHighlights);
	const windowStyle = useWorkflowViewStore((state) => state.windowStyle);
	const setWindowStyle = useWorkflowViewStore((state) => state.setWindowStyle);

	const { layout, highlights: drawn } = switcherStateOf(mode, isLensOpen);
	// Where the layout draws highlights the canvas is the truth (the lens also opens
	// from its own canvas control); elsewhere the switches wait as last set.
	const highlights: ViewHighlights = layout === 'flow' ? drawn : parked;

	const apply = (nextLayout: ShownLayout, nextHighlights: ViewHighlights) => {
		const target = targetOf(nextLayout, nextHighlights);
		setParked(nextHighlights);
		if (target.mode !== mode) setMode(target.mode);
		if (target.isLensOpen !== isLensOpen) onToggleLens();
	};

	return {
		layout,
		highlights,
		activeHighlights: activeHighlightsOf(layout, highlights),
		windowStyle,
		selectLayout: (next: ShownLayout) => apply(next, highlights),
		toggleHighlight: (highlight: ViewHighlight) => {
			if (isHighlightAllowed(layout, highlight)) apply(layout, toggledHighlights(highlights, highlight));
		},
		setWindowStyle,
	};
};
