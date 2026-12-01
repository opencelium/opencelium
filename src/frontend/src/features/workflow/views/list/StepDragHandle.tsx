import type { DragEvent } from 'react';
import { Icon } from '@shared/ui/primitives/Icon';

type Props = {
	stepId: string;
	/** Why the step can't be dragged right now; null when it can. */
	disabledReason: string | null;
	label: string;
	onDragStart: (stepId: string, event: DragEvent<HTMLElement>) => void;
	onDragEnd: () => void;
};

export function StepDragHandle({ stepId, disabledReason, label, onDragStart, onDragEnd }: Props) {
	const isDisabled = disabledReason !== null;
	// A native title instead of the Tooltip primitive: an antd tooltip stays pinned
	// over the list for the whole drag because no mouseleave fires until the drop.
	return <span className={`workflowViewListDragHandle${isDisabled ? ' workflowViewListDragHandle--disabled' : ''}`}
		draggable={!isDisabled} title={disabledReason ?? label} aria-label={disabledReason ?? label}
		aria-disabled={isDisabled} data-testid={`workflow-view-list-drag-${stepId}`}
		onDragStart={(event) => onDragStart(stepId, event)} onDragEnd={onDragEnd}
		// A double-click on the handle is a missed drag, not a request for the step's editor.
		onDoubleClick={(event) => event.stopPropagation()}>
		<Icon name='drag-handle' size={14} isSubtle />
	</span>;
}
