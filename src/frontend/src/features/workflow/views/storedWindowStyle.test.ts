import { afterEach, describe, expect, it, vi } from 'vitest';
import { CUSTOM_VIEW_PRESETS } from './customViewPresets';

const STORAGE_KEY = 'opencelium:workflow-view';
const stored = (extra: Record<string, unknown>) => JSON.stringify({ mode: 'detail',
	custom: CUSTOM_VIEW_PRESETS.standard, saved: [], ...extra });

// The store reads storage once, when its module loads.
const loadStore = async () => {
	vi.resetModules();
	return (await import('./workflowViewStore')).useWorkflowViewStore.getState();
};

describe('stored window style', () => {
	afterEach(() => localStorage.clear());

	it('drops a style saved before the popover stopped saving its inspector', async () => {
		localStorage.setItem(STORAGE_KEY, stored({ windowStyle: 'inspector' }));
		const state = await loadStore();
		expect(state.windowStyle).toBe('modal');
		expect(state.mode).toBe('detail');
	});

	it('keeps a style chosen since then', async () => {
		localStorage.setItem(STORAGE_KEY, stored({ windowStyle: 'drawer', windowStyleVersion: 2 }));
		expect((await loadStore()).windowStyle).toBe('drawer');
	});

	it('stores the current version with the next change', async () => {
		localStorage.setItem(STORAGE_KEY, stored({ windowStyle: 'inspector' }));
		(await loadStore()).setWindowStyle('inspector');
		expect(JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '{}')).toMatchObject({
			windowStyle: 'inspector', windowStyleVersion: 2 });
		expect((await loadStore()).windowStyle).toBe('inspector');
	});
});
