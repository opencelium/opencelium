import { useCoreWorkflow } from '@entities/coreWorkflows/context';
import { ResponseDialog } from '../request-editor/ResponseDialog/ResponseDialog';
import { MethodConfigDialog } from '../request-editor/MethodConfigDialog/MethodConfigDialog';
import { ConditionBuilderDialog } from '../condition-builder/ConditionBuilder';
import { AggregatorConfigDialog } from '../aggregator/AggregatorConfigDialog';
import { ChangeConnectorDialog } from '../change-connector/ChangeConnectorDialog';
import { ConnectorImageDialog } from '../connector-image/ConnectorImageDialog';
import { RequestPlaygroundDialog } from '../../request-playground/ui/RequestPlaygroundDialog';
import { GlobalWritesDialog } from '../global-writes/GlobalWritesDialog';
import { NotificationDialog } from '../../notification/ui/dialog/NotificationDialog';
import type { WorkflowNodeEditorsProps } from './WorkflowNodeEditors.types';

export const WorkflowNodeEditors = ({ response, method, condition, globalWrites,
	aggregator, connector, connectorImage, requestPlayground, notification }: WorkflowNodeEditorsProps) => {
	const core = useCoreWorkflow();
	return <>
		<ResponseDialog {...response} />
		<MethodConfigDialog {...method} />
		<ConditionBuilderDialog {...condition} />
		{!core && <GlobalWritesDialog {...globalWrites} />}
		{!core && <AggregatorConfigDialog {...aggregator} />}
		<ChangeConnectorDialog {...connector} />
		{!core && <ConnectorImageDialog {...connectorImage} />}
		{!core && <RequestPlaygroundDialog {...requestPlayground} />}
		{!core && <NotificationDialog {...notification} />}
	</>;
};
