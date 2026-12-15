import { describe, expect, it } from 'vitest';
import { activeHighlightsOf, HIGHLIGHT_CAPABILITY, NO_HIGHLIGHTS, switcherStateOf, targetOf, toggledHighlights,
	unavailableReasonOf } from './viewSwitcherModel';

describe('view switcher capability map', () => {
	it('lets only Flow draw highlights', () => {
		expect(HIGHLIGHT_CAPABILITY).toEqual({ flow: ['data', 'versions'], detail: [], swimlanes: [], list: [], custom: [] });
	});

	it.each([
		['list', 'notInList'],
		['detail', 'onlyInFlow'],
		['swimlanes', 'onlyInFlow'],
		['custom', 'onlyInFlow'],
	] as const)('gives %s the reason %s for both highlights', (layout, reason) => {
		expect(unavailableReasonOf(layout, 'data')).toBe(reason);
		expect(unavailableReasonOf(layout, 'versions')).toBe(reason);
	});

	it('gives Flow no reason', () => {
		expect(unavailableReasonOf('flow', 'data')).toBeNull();
		expect(unavailableReasonOf('flow', 'versions')).toBeNull();
	});
});

describe('reading the stored mode', () => {
	it('reads the old switcher modes as a layout and highlights', () => {
		expect(switcherStateOf('flow', false)).toEqual({ layout: 'flow', highlights: NO_HIGHLIGHTS });
		expect(switcherStateOf('flow', true)).toEqual({ layout: 'flow', highlights: { data: true, versions: false } });
		expect(switcherStateOf('versions', false)).toEqual({ layout: 'flow', highlights: { data: false, versions: true } });
		expect(switcherStateOf('detail', false)).toEqual({ layout: 'detail', highlights: NO_HIGHLIGHTS });
		expect(switcherStateOf('swimlanes', false)).toEqual({ layout: 'swimlanes', highlights: NO_HIGHLIGHTS });
		expect(switcherStateOf('list', false)).toEqual({ layout: 'list', highlights: NO_HIGHLIGHTS });
		expect(switcherStateOf('custom', false)).toEqual({ layout: 'custom', highlights: NO_HIGHLIGHTS });
	});
});

describe('writing a layout and highlights back', () => {
	it('shows Versions with the compare view and Data flow with the lens', () => {
		expect(targetOf('flow', { data: false, versions: true })).toEqual({ mode: 'versions', isLensOpen: false });
		expect(targetOf('flow', { data: true, versions: false })).toEqual({ mode: 'flow', isLensOpen: true });
	});

	it('drops highlights a layout cannot draw', () => {
		expect(targetOf('list', { data: true, versions: true })).toEqual({ mode: 'list', isLensOpen: false });
		expect(targetOf('detail', { data: false, versions: true })).toEqual({ mode: 'detail', isLensOpen: false });
	});

	it('lists only the highlights that are drawn', () => {
		expect(activeHighlightsOf('flow', { data: true, versions: false })).toEqual(['data']);
		expect(activeHighlightsOf('list', { data: true, versions: false })).toEqual([]);
	});

	it('turns the other highlight off when one goes on, and leaves it alone when one goes off', () => {
		expect(toggledHighlights({ data: true, versions: false }, 'versions')).toEqual({ data: false, versions: true });
		expect(toggledHighlights({ data: true, versions: false }, 'data')).toEqual(NO_HIGHLIGHTS);
		expect(toggledHighlights(NO_HIGHLIGHTS, 'data')).toEqual({ data: true, versions: false });
	});
});
