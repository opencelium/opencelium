import type { ComponentProps } from 'react';
import type { WorkflowCanvas } from '../WorkflowCanvas/WorkflowCanvas';
import type { WorkflowViewHostProps } from '../../views/WorkflowViewHost';

export type WorkflowMainProps = {
	loading: boolean;
	canvas: Omit<ComponentProps<typeof WorkflowCanvas>, 'children'>;
	views: Pick<WorkflowViewHostProps, 'onOpenEditor' | 'onPeekStep' | 'onMoveStep' | 'comments' | 'joints' | 'versions'>;
};
