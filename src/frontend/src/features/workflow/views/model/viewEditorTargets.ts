import type { IconName } from '@shared/ui/primitives/Icon/Icon.types';
import type { WorkflowNodeModel } from '../../types/workflow.types';

export type ViewEditorTarget = 'url' | 'header' | 'body' | 'response' | 'condition' | 'notification';

/** Same labels and icons as the node context menu, so an action reads alike in both places. */
export const VIEW_EDITOR_TARGETS: Record<ViewEditorTarget, { labelKey: string; icon: IconName }> = {
	url: { labelKey: 'contextMenu.url', icon: 'link' },
	header: { labelKey: 'contextMenu.header', icon: 'list' },
	body: { labelKey: 'contextMenu.body', icon: 'code' },
	response: { labelKey: 'contextMenu.showResponse', icon: 'eye' },
	condition: { labelKey: 'contextMenu.openConfiguration', icon: 'settings' },
	notification: { labelKey: 'notification.contextMenu.open', icon: 'bell' },
};

const REQUEST_TARGETS: ViewEditorTarget[] = ['url', 'header', 'body', 'response'];

/** The editors a step can be opened in, mirroring what its context menu offers. */
export const editorTargetsOf = (node: WorkflowNodeModel): ViewEditorTarget[] => {
	switch (node.type) {
		case 'connector':
		case 'system':
		case 'trigger-connection': return REQUEST_TARGETS;
		case 'notification': return ['notification'];
		case 'if':
		case 'loop': return ['condition'];
		case 'start':
		case 'comment': return [];
		default: {
			const _exhaustive: never = node;
			return _exhaustive;
		}
	}
};
