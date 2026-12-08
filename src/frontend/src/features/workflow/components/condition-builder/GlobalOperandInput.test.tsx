import { useState, type ReactNode } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { GlobalOperandInput } from './GlobalOperandInput';

// Provider-free stand-ins: the picker needs its scope provider and the API, neither is tested here.
vi.mock('@entities/globalVariable/ui/picker/GlobalVariableSelect', () => ({
	GlobalVariableSelect: ({ value, onChange }: { value?: string; onChange: (name: string) => void }) => (
		<button data-testid="variable" onClick={() => onChange('other')}>{value ?? ''}</button>
	),
}));
vi.mock('@shared/i18n/hooks/useI18n', () => ({
	useI18n: () => ({ t: (key: string, options?: { iterators?: string }) => options?.iterators ? `${key}:${options.iterators}` : key }),
}));
vi.mock('@shared/ui/primitives/Tooltip', () => ({
	Tooltip: ({ content, children }: { content: string; children: ReactNode }) => <div data-testid="path-tooltip" data-content={content}>{children}</div>,
}));

/** The rule that holds the operand: it keeps whatever the input writes, as the real one does. */
function Host({ initial, iterators = [] }: { initial: string; iterators?: string[] }) {
	const [value, setValue] = useState(initial);
	return <>
		<GlobalOperandInput value={value} side="left" iterators={iterators} onChange={setValue} />
		<output data-testid="operand">{value}</output>
	</>;
}

const pathInput = () => screen.getByTestId('workflow-condition-global-path-left') as HTMLInputElement;
const operand = () => screen.getByTestId('operand').textContent;
const type = (text: string) => {
	fireEvent.focus(pathInput());
	fireEvent.change(pathInput(), { target: { value: text } });
};

describe('GlobalOperandInput', () => {
	it('shows the variable and its path apart', () => {
		render(<Host initial="{{global.devices.new_devices}}" />);
		expect(screen.getByTestId('variable').textContent).toBe('devices');
		expect(pathInput().value).toBe('.new_devices');
	});

	it('writes a path into the reference, adding the leading dot', () => {
		render(<Host initial="{{global.devices}}" />);
		type('new_devices');
		expect(operand()).toBe('{{global.devices.new_devices}}');
	});

	it('takes a path that names the iterator of a surrounding loop', () => {
		render(<Host initial="{{global.devices}}" iterators={['i']} />);
		type('.new_devices[i].hostname');
		expect(operand()).toBe('{{global.devices.new_devices[i].hostname}}');
		expect(pathInput().getAttribute('aria-invalid')).toBe('false');
	});

	it('marks an iterator no surrounding loop has, and says which', () => {
		render(<Host initial="{{global.devices}}" iterators={['i']} />);
		type('.new_devices[j].hostname');
		expect(operand()).toBe('{{global.devices.new_devices[j].hostname}}');
		expect(pathInput().getAttribute('aria-invalid')).toBe('true');
		expect(screen.getByTestId('path-tooltip').getAttribute('data-content'))
			.toBe('placeholders.globalPathStrayIterator:[j]');
	});

	it('takes the current part of a split', () => {
		render(<Host initial="{{global.csv}}" iterators={['k']} />);
		type('[k]~');
		expect(operand()).toBe('{{global.csv[k]~}}');
		expect(pathInput().getAttribute('aria-invalid')).toBe('false');
	});

	it('keeps a half-typed path out of the reference and marks it', () => {
		render(<Host initial="{{global.devices.new_devices}}" />);
		type('.new_devices[');
		expect(operand()).toBe('{{global.devices.new_devices}}');
		expect(pathInput().value).toBe('.new_devices[');
		expect(pathInput().getAttribute('aria-invalid')).toBe('true');
		fireEvent.blur(pathInput());
		expect(pathInput().value).toBe('.new_devices');
	});

	it('keeps the path when another variable is picked', () => {
		render(<Host initial="{{global.devices.new_devices}}" />);
		fireEvent.click(screen.getByTestId('variable'));
		expect(operand()).toBe('{{global.other.new_devices}}');
	});

	it('has no path field before a variable is picked', () => {
		render(<Host initial="" />);
		expect(pathInput().disabled).toBe(true);
	});
});
