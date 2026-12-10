import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { NodeContextMenu } from './NodeContextMenu';
import type { NodeContextMenuProps } from './NodeContextMenu.types';

// The entries are not what these tests are about; only the dismissal is.
vi.mock('./NodeContextMenuSections', () => ({
	NodeContextMenuSections: () => <button type='button'>entry</button>,
}));

class ResizeObserverStub {
	observe() {}
	unobserve() {}
	disconnect() {}
}
globalThis.ResizeObserver ??= ResizeObserverStub as unknown as typeof ResizeObserver;

const renderMenu = (onClose: () => void) => {
	const noop = vi.fn();
	const props = {
		menu: { nodeId: 'n1', x: 10, y: 10, kind: 'process' },
		node: null,
		onClose,
		canPasteNodes: false,
		canEditGraph: true,
		onCopyNodes: noop, onPasteNodes: noop, onChangeLabel: noop, onOpenRequestEditor: noop,
		onOpenConditionEditor: noop, onShowResponse: noop, onTryRequest: noop, onOpenAggregatorEditor: noop,
		onOpenGlobalWritesEditor: noop, onOpenConnectorEditor: noop, onOpenNotificationEditor: noop,
		onDuplicateNode: noop, onDeleteNode: noop,
	} as unknown as NodeContextMenuProps;
	return render(<>
		{/* Stands in for xyflow's pane and nodes: d3-zoom and d3-drag stop the press from bubbling. */}
		<div data-testid='canvas' onMouseDown={(event) => event.nativeEvent.stopImmediatePropagation()} />
		<NodeContextMenu {...props} />
	</>);
};

describe('NodeContextMenu dismissal', () => {
	it('closes on a press outside it, even where the target stops propagation', () => {
		const onClose = vi.fn();
		renderMenu(onClose);
		fireEvent.mouseDown(screen.getByTestId('canvas'));
		expect(onClose).toHaveBeenCalledTimes(1);
	});

	it('closes on a plain press elsewhere in the page', () => {
		const onClose = vi.fn();
		renderMenu(onClose);
		fireEvent.mouseDown(document.body);
		expect(onClose).toHaveBeenCalledTimes(1);
	});

	it('stays open on a press inside it', () => {
		const onClose = vi.fn();
		renderMenu(onClose);
		fireEvent.mouseDown(screen.getByText('entry'));
		expect(onClose).not.toHaveBeenCalled();
	});

	it('closes on Escape', () => {
		const onClose = vi.fn();
		renderMenu(onClose);
		fireEvent.keyDown(window, { key: 'Escape' });
		expect(onClose).toHaveBeenCalledTimes(1);
	});
});
