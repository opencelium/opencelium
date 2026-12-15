import { useState } from 'react';
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import en from '@shared/i18n/locales/en/workflow.json';
import { CUSTOM_VIEW_PRESETS } from '../customViewPresets';

vi.mock('@shared/i18n/hooks/useI18n', () => ({ useI18n: () => ({ t: (key: string) => {
	const value = key.split('.').reduce<unknown>((node, part) =>
		node && typeof node === 'object' ? (node as Record<string, unknown>)[part] : undefined, en);
	return typeof value === 'string' ? value : key;
} }) }));

vi.mock('@shared/ui/primitives/Icon', () => ({ Icon: ({ name }: { name: string }) => <i data-icon={name} /> }));

const STORAGE_KEY = 'opencelium:workflow-view';

// The store reads storage once, when its module loads; each test loads it afresh.
const loadSwitcher = async (stored?: Record<string, unknown>) => {
	if (stored) localStorage.setItem(STORAGE_KEY, JSON.stringify(stored));
	vi.resetModules();
	const [{ WorkflowViewSwitcher }, { useWorkflowViewStore }] = await Promise.all([
		import('./WorkflowViewSwitcher'), import('../workflowViewStore')]);
	function Page() {
		const [isLensOpen, setIsLensOpen] = useState(false);
		return <div id='root'>
			<WorkflowViewSwitcher isLensOpen={isLensOpen} onToggleLens={() => setIsLensOpen((open) => !open)} />
			<button type='button'>outside</button>
		</div>;
	}
	render(<Page />);
	return useWorkflowViewStore;
};

const modeButton = () => screen.getByTestId('workflow-view-switcher');
const openMenu = () => fireEvent.click(modeButton());
const menu = () => screen.queryByRole('dialog', { name: 'View options' });
const radio = (name: RegExp) => screen.getByRole('radio', { name });
const highlight = (name: RegExp) => screen.getByRole('switch', { name });

beforeEach(() => localStorage.clear());
afterEach(cleanup);

describe('workflow view switcher', () => {
	it('names the layout, the drawn highlights and how steps open', async () => {
		await loadSwitcher({ mode: 'flow', custom: CUSTOM_VIEW_PRESETS.standard, windowStyle: 'drawer', windowStyleVersion: 2 });
		expect(modeButton()).toHaveTextContent('Flow');
		expect(modeButton()).toHaveTextContent('Open as: Drawer');
		expect(screen.queryByTestId('workflow-view-chip-data')).toBeNull();
		openMenu();
		fireEvent.click(highlight(/Data flow/));
		expect(screen.getByTestId('workflow-view-chip-data')).toHaveTextContent('Data flow');
		expect(screen.getByTestId('workflow-view-summary')).toHaveTextContent('Showing Flow + Data flow · Drawer');
	});

	it('applies each layout and window style at once and keeps the menu open', async () => {
		const store = await loadSwitcher();
		openMenu();
		for (const [name, mode] of [[/^Details/, 'detail'], [/^Swim lanes/, 'swimlanes'], [/^List/, 'list'], [/^Flow/, 'flow']] as const) {
			fireEvent.click(radio(name));
			expect(store.getState().mode).toBe(mode);
			expect(radio(name)).toHaveAttribute('aria-checked', 'true');
			expect(menu()).not.toBeNull();
		}
		expect(modeButton()).toHaveTextContent('Flow');
		for (const [name, style, label] of [[/^Inspector/, 'inspector', 'Inspector'], [/^Focus/, 'focus', 'Focus'],
			[/^Dialog/, 'modal', 'Dialog']] as const) {
			fireEvent.click(radio(name));
			expect(store.getState().windowStyle).toBe(style);
			expect(modeButton()).toHaveTextContent(`Open as: ${label}`);
			expect(menu()).not.toBeNull();
		}
	});

	it('switches each highlight on and off; one on turns the other off', async () => {
		const store = await loadSwitcher();
		openMenu();
		fireEvent.click(highlight(/Versions/));
		expect(store.getState().mode).toBe('versions');
		expect(highlight(/Versions/)).toHaveAttribute('aria-checked', 'true');
		fireEvent.click(highlight(/Data flow/));
		expect(store.getState().mode).toBe('flow');
		expect(highlight(/Data flow/)).toHaveAttribute('aria-checked', 'true');
		expect(highlight(/Versions/)).toHaveAttribute('aria-checked', 'false');
		fireEvent.click(highlight(/Data flow/));
		expect(highlight(/Data flow/)).toHaveAttribute('aria-checked', 'false');
	});

	it('disables both highlights in List and brings them back with Flow', async () => {
		await loadSwitcher();
		openMenu();
		fireEvent.click(highlight(/Data flow/));
		fireEvent.click(radio(/^List/));
		expect(highlight(/Data flow/)).toBeDisabled();
		expect(highlight(/Versions/)).toBeDisabled();
		expect(highlight(/Data flow/)).toHaveTextContent('Not available in List');
		expect(screen.queryByTestId('workflow-view-chip-data')).toBeNull();
		fireEvent.click(radio(/^Flow/));
		expect(highlight(/Data flow/)).toHaveAttribute('aria-checked', 'true');
		expect(screen.getByTestId('workflow-view-chip-data')).toBeInTheDocument();
	});

	it.each([[/^Details/], [/^Swim lanes/]])('disables both highlights in %s as only available in Flow', async (name) => {
		await loadSwitcher();
		openMenu();
		fireEvent.click(radio(name));
		expect(highlight(/Data flow/)).toBeDisabled();
		expect(highlight(/Versions/)).toHaveTextContent('Only available in Flow');
	});

	it('closes on Escape and on a press outside, returning focus to the button', async () => {
		await loadSwitcher();
		openMenu();
		fireEvent.keyDown(radio(/^Flow/), { key: 'Escape' });
		expect(menu()).toBeNull();
		expect(modeButton()).toHaveFocus();
		openMenu();
		fireEvent.pointerDown(screen.getByText('outside'));
		expect(menu()).toBeNull();
		expect(modeButton()).toHaveFocus();
		expect(modeButton()).toHaveAttribute('aria-expanded', 'false');
	});

	it('opens the Custom view and closes the menu from Custom…', async () => {
		const store = await loadSwitcher();
		openMenu();
		fireEvent.click(screen.getByTestId('workflow-view-custom'));
		expect(store.getState().mode).toBe('custom');
		expect(menu()).toBeNull();
		expect(modeButton()).toHaveTextContent('Custom');
		expect(modeButton()).toHaveFocus();
	});

	it.each([
		['versions', 'Flow', 'Versions'],
		['custom', 'Custom', null],
		['swimlanes', 'Swim lanes', null],
	] as const)('loads a %s view stored by the old switcher', async (mode, layout, chip) => {
		await loadSwitcher({ mode, custom: CUSTOM_VIEW_PRESETS.standard, saved: [], windowStyle: 'popover', windowStyleVersion: 2 });
		expect(modeButton()).toHaveTextContent(layout);
		expect(modeButton()).toHaveTextContent('Open as: Popover');
		if (chip) expect(screen.getByTestId('workflow-view-chip-versions')).toHaveTextContent(chip);
	});

	it('moves with the arrow keys in the radio groups, tabs in order and toggles a switch with Space', async () => {
		const store = await loadSwitcher();
		const user = userEvent.setup();
		await act(() => user.click(modeButton()));
		await user.tab();
		expect(radio(/^Flow/)).toHaveFocus();
		await user.keyboard('{ArrowDown}');
		expect(radio(/^Details/)).toHaveFocus();
		expect(store.getState().mode).toBe('detail');
		await user.keyboard('{ArrowUp}{ArrowUp}');
		expect(radio(/^List/)).toHaveFocus();
		await user.keyboard('{ArrowDown}');
		expect(radio(/^Flow/)).toHaveFocus();
		await user.tab();
		expect(highlight(/Data flow/)).toHaveFocus();
		await user.keyboard(' ');
		expect(highlight(/Data flow/)).toHaveAttribute('aria-checked', 'true');
		await user.tab();
		expect(highlight(/Versions/)).toHaveFocus();
		await user.tab();
		expect(radio(/^Dialog/)).toHaveFocus();
		await user.keyboard('{ArrowDown}');
		expect(store.getState().windowStyle).toBe('inspector');
		await user.tab();
		expect(screen.getByTestId('workflow-view-custom')).toHaveFocus();
	});
});
