import type { KeyboardEvent as ReactKeyboardEvent } from 'react';
import type { WorkflowContextMenu } from '../../types/workflow.types';
import { editorTargetsOf, type ViewEditorTarget } from '../model/viewEditorTargets';
import type { ViewStep } from '../model/viewSteps';

type Params = {
	/** The rows in the order they are displayed — after filtering and sorting. */
	steps: ViewStep[];
	isEditLocked: boolean;
	onSelectNode: (nodeId: string | null) => void;
	onOpenEditor: (nodeId: string, target: ViewEditorTarget) => void;
	onOpenContextMenu?: (menu: WorkflowContextMenu | null) => void;
};

/** What Enter opens — the editor a double-click opens on the canvas. */
const defaultTargetOf = (step: ViewStep): ViewEditorTarget | null => {
	const targets = editorTargetsOf(step.node);
	return targets.includes('body') ? 'body' : targets[0] ?? null;
};

/** ↑/↓ move the selection through the visible rows, Enter opens the step, the menu key its context menu. */
export const buildStepListKeyHandler = ({ steps, isEditLocked, onSelectNode, onOpenEditor, onOpenContextMenu }: Params) =>
	(event: ReactKeyboardEvent<HTMLElement>) => {
		if ((event.target as HTMLElement).closest('input, textarea, button')) return;
		const index = steps.findIndex((step) => step.node.selected);
		const current = index >= 0 ? steps[index] : null;
		const move = (delta: number) => {
			const next = steps[Math.min(steps.length - 1, Math.max(0, index + delta))];
			if (!next) return;
			event.preventDefault();
			onSelectNode(next.id);
			document.querySelector(`[data-step-id="${CSS.escape(next.id)}"]`)?.scrollIntoView({ block: 'nearest' });
		};
		switch (event.key) {
			case 'ArrowDown': return move(index < 0 ? 0 : 1);
			case 'ArrowUp': return move(index < 0 ? 0 : -1);
			case 'Enter': {
				const target = current ? defaultTargetOf(current) : null;
				if (!current || !target || isEditLocked) return;
				event.preventDefault();
				onOpenEditor(current.id, target);
				return;
			}
			case 'ContextMenu':
			case 'F10': {
				if (!current || current.kind === 'start' || (event.key === 'F10' && !event.shiftKey)) return;
				event.preventDefault();
				const rect = document.querySelector(`[data-step-id="${CSS.escape(current.id)}"]`)?.getBoundingClientRect();
				onOpenContextMenu?.({ nodeId: current.id, x: rect?.left ?? 0, y: (rect?.bottom ?? 0) + 4,
					kind: current.node.type });
				return;
			}
			default: return;
		}
	};
