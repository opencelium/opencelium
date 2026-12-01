import { beforeEach, describe, expect, it } from 'vitest';
import { selectWindowStyle, useWorkflowViewStore } from './workflowViewStore';

describe('selectWindowStyle', () => {
	it('shows the open window in its temporary style whatever style is chosen', () => {
		expect(selectWindowStyle({ temporaryStyle: 'popover', windowStyle: 'modal' })).toBe('popover');
		expect(selectWindowStyle({ temporaryStyle: 'inspector', windowStyle: 'modal' })).toBe('inspector');
	});

	it('uses the chosen style otherwise', () => {
		expect(selectWindowStyle({ temporaryStyle: null, windowStyle: 'modal' })).toBe('modal');
		expect(selectWindowStyle({ temporaryStyle: null, windowStyle: 'drawer' })).toBe('drawer');
	});
});

describe('temporary window styles', () => {
	beforeEach(() => useWorkflowViewStore.setState({ windowStyle: 'modal', temporaryStyle: null }));

	it('leave the chosen style alone, through focus mode and back', () => {
		const store = useWorkflowViewStore.getState();
		store.setTemporaryStyle('inspector');
		store.enterFocus();
		expect(useWorkflowViewStore.getState()).toMatchObject({ temporaryStyle: 'focus', windowStyle: 'modal' });
		useWorkflowViewStore.getState().leaveFocus();
		expect(useWorkflowViewStore.getState()).toMatchObject({ temporaryStyle: 'inspector', windowStyle: 'modal' });
	});

	it('give way when a style is chosen', () => {
		useWorkflowViewStore.getState().setTemporaryStyle('popover');
		useWorkflowViewStore.getState().setWindowStyle('drawer');
		expect(useWorkflowViewStore.getState()).toMatchObject({ temporaryStyle: null, windowStyle: 'drawer' });
	});
});
