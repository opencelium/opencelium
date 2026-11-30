import { useState } from 'react';
import { resolveConnectorIconUrl } from '@entities/connector/model/iconUrl';
import { Icon } from '@shared/ui/primitives/Icon';
import type { IconName } from '@shared/ui/primitives/Icon/Icon.types';
import type { WorkflowNodeModel } from '../../types/workflow.types';

const iconNameOf = (node: WorkflowNodeModel): IconName => {
	switch (node.type) {
		case 'start': return 'play';
		case 'if': return 'if';
		case 'loop': return 'loop';
		case 'system': return 'globe';
		case 'notification': return 'bell';
		case 'trigger-connection': return 'webhook';
		case 'connector':
		case 'comment': return 'connector';
		default: {
			const _exhaustive: never = node;
			return _exhaustive;
		}
	}
};

type Props = { node: WorkflowNodeModel; size: number };

/** The connector's own image where it has one, the node kind's icon otherwise. */
export function ViewStepLogo({ node, size }: Props) {
	const iconUrl = node.type === 'connector' ? resolveConnectorIconUrl(node.data.connector?.icon) : null;
	const [failedUrl, setFailedUrl] = useState<string | null>(null);

	if (iconUrl && failedUrl !== iconUrl) {
		return <img className='workflowViewLogoImage' src={iconUrl} alt='' draggable={false}
			style={{ width: size, height: size }} onError={() => setFailedUrl(iconUrl)} />;
	}
	return <Icon name={iconNameOf(node)} size={size} isSubtle />;
}
