import { useState, type ReactNode } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { GlobalReferenceInput } from './GlobalReferenceInput';

// Provider-free stand-ins: the picker needs its scope provider and the API, neither is tested here.
vi.mock('@entities/globalVariable/ui/picker/GlobalVariableSelect', () => ({
	GlobalVariableSelect: ({ value, onChange }: { value?: string; onChange: (name: string, item?: { kind: string }) => void }) => (
		<>
			<button data-testid="variable" onClick={() => onChange('other', { kind: 'CONSTANT' })}>{value ?? ''}</button>
			<button data-testid="script" onClick={() => onChange('format', { kind: 'SCRIPT' })} />
		</>
	),
}));
vi.mock('@shared/i18n/hooks/useI18n', () => ({
	useI18n: () => ({ t: (key: string, options?: { iterators?: string }) => options?.iterators ? `${key}:${options.iterators}` : key }),
}));
vi.mock('@shared/ui/primitives/Tooltip', () => ({
	Tooltip: ({ content, children }: { content: string; children: ReactNode }) => <div data-testid="path-tooltip" data-content={content}>{children}</div>,
}));

/** The rule that holds the operand: it keeps whatever the input writes, as the real one does. */
function Host({ initial, iterators = [], onPendingChange, onSubmit }: {
	initial: string;
	iterators?: string[];
	onPendingChange?: (isPending: boolean) => void;
	onSubmit?: () => void;
}) {
	const [value, setValue] = useState(initial);
	return <>
		<GlobalReferenceInput value={value} iterators={iterators} selectTestId="variable-select"
			pathTestId="workflow-condition-global-path-left" onChange={setValue}
			onPendingChange={onPendingChange} onSubmit={onSubmit} />
		<output data-testid="operand">{value}</output>
	</>;
}

const pathInput = () => screen.getByTestId('workflow-condition-global-path-left') as HTMLInputElement;
const operand = () => screen.getByTestId('operand').textContent;
const type = (text: string) => {
	fireEvent.focus(pathInput());
	fireEvent.change(pathInput(), { target: { value: text } });
};

describe('GlobalReferenceInput', () => {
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

	it('is the whole variable again once the path is cleared', () => {
		render(<Host initial="{{global.devices.new_devices[0].hostname}}" />);
		type('');
		expect(operand()).toBe('{{global.devices}}');
		expect(pathInput().getAttribute('aria-invalid')).toBe('false');
	});

	it('says while the typed path is not yet in the reference', () => {
		const onPendingChange = vi.fn();
		render(<Host initial="{{global.devices}}" onPendingChange={onPendingChange} />);
		type('.new_devices[');
		expect(onPendingChange).toHaveBeenLastCalledWith(true);
		type('.new_devices[0]');
		expect(onPendingChange).toHaveBeenLastCalledWith(false);
		type('.new_devices[');
		fireEvent.blur(pathInput());
		expect(onPendingChange).toHaveBeenLastCalledWith(false);
	});

	it('submits on Enter in the path field', () => {
		const onSubmit = vi.fn();
		render(<Host initial="{{global.devices}}" onSubmit={onSubmit} />);
		fireEvent.keyDown(pathInput(), { key: 'Enter', code: 'Enter', keyCode: 13, charCode: 13 });
		expect(onSubmit).toHaveBeenCalledOnce();
	});

	it('drops the path and locks the field for a script, which has no value to walk', () => {
		render(<Host initial="{{global.devices.new_devices}}" />);
		fireEvent.click(screen.getByTestId('script'));
		expect(operand()).toBe('{{global.format}}');
		expect(pathInput().disabled).toBe(true);
		fireEvent.click(screen.getByTestId('variable'));
		expect(pathInput().disabled).toBe(false);
	});
});
