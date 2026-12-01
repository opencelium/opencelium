import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { KitProvider } from '@app/providers/ui/KitProvider';
import { HeaderAddRow } from './HeaderAddRow';

vi.mock('@shared/i18n/hooks/useI18n', () => ({
	useI18n: () => ({ t: (key: string) => key, lang: 'en' }),
}));

const renderRow = (onAdd = vi.fn()) => {
	render(<KitProvider initialSystem='ant'><HeaderAddRow existingNames={new Set(['Content-Type'])} onAdd={onAdd} onCancel={vi.fn()} /></KitProvider>);
	return onAdd;
};
const type = (testId: string, value: string) =>
	fireEvent.change(screen.getByTestId(testId), { target: { value } });

describe('HeaderAddRow', () => {
	it('adds a new header with its trimmed name', () => {
		const onAdd = renderRow();
		type('workflow-header-add-name', ' X-Trace ');
		type('workflow-header-add-value', 'on');
		fireEvent.click(screen.getByTestId('workflow-header-add-confirm'));
		expect(onAdd).toHaveBeenCalledWith('X-Trace', 'on');
	});

	it('refuses a name the method already sends, whatever its case', () => {
		const onAdd = renderRow();
		type('workflow-header-add-name', 'content-type');
		expect(screen.getByTestId('workflow-header-add-confirm')).toBeDisabled();
		fireEvent.keyDown(screen.getByTestId('workflow-header-add-name'), { key: 'Enter' });
		expect(onAdd).not.toHaveBeenCalled();
	});
});
