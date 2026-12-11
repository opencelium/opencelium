import { ALL_COLORS } from '../constants/colors';
import { MethodType } from '../types/connection';
import { getMethodLabel, isHttpRequestNodeType } from '../utils/methodNodeTypes';
import { readConfigBody } from '../utils/requestBody';
import type { WorkflowNodeModel } from '../types/workflow.types';
import {
	buildPayloadData,
	normalizePayloadColor,
	serializeHeaderReferences,
	serializePayloadData,
	serializeReferenceString,
} from './connectionPayload.references';

const nodeKind = (node: WorkflowNodeModel) => node.type;

const resolveMethodType = (node: WorkflowNodeModel): MethodType => {
	switch (nodeKind(node)) {
		case 'system': return MethodType.HttpRequest;
		case 'trigger-connection': return MethodType.Webhook;
		// Sent as a plain HTTP POST until the backend has a dedicated notification method type.
		case 'notification': return MethodType.HttpRequest;
		default: return MethodType.Connector;
	}
};

export const buildMethodPayload = (
	node: WorkflowNodeModel,
	index: string,
	order: number,
	resolvedColor?: string,
	resolvedJump?: string,
) => {
	const config = node.data.methodConfig as any;
	const endpointArgs = config?.endpointArgs ?? {};
	const kind = nodeKind(node);
	const isHttpRequest = isHttpRequestNodeType(kind);
	const connectorData = isHttpRequest ? null : node.data.connector;
	// Notification text embeds references mid-sentence ("Order {%…%} shipped"). The backend
	// finds those only in their wrapped form; unwrapped, it reads the whole string as one
	// reference. So unlike other methods, header values and body keep the `{%…%}` wrapper.
	const keepsWrappedReferences = kind === 'notification';
	const label = getMethodLabel(node);
	const response = config?.response ?? (isHttpRequest
		? {
			responseId: `response-${node.id}`,
			success: { status: '200', header: {}, body: buildPayloadData({}) },
			fail: { status: '500', header: {}, body: buildPayloadData({}) },
		}
		: undefined);

	return {
		id: node.id,
		name: config?.name ?? node.data.subtitle,
		...(label ? { label } : {}),
		index,
		methodType: resolveMethodType(node),
		dataAggregator: node.data.dataAggregator ?? null,
		...(node.data.globalWrites ? { globalWrites: node.data.globalWrites } : {}),
		color: normalizePayloadColor(
			resolvedColor ?? (node.data as any).color,
			ALL_COLORS[order % ALL_COLORS.length],
		),
		...(resolvedJump ? { jump: resolvedJump } : {}),
		// Serialized explicitly rather than spread: node.data.connector also carries
		// client-only connector-health fields (status/lastTestError/lastCheckedAt,
		// hydrated from the connector list) and holds the invoker's name under
		// `invokerName`, which is not the property the backend expects — it reads
		// `invoker` (see the normalizer, which accepts a name or an object).
		connector: connectorData
			? {
				connectorId: connectorData.connectorId,
				title: connectorData.title,
				icon: connectorData.icon ?? null,
				invoker: connectorData.invokerName ?? null,
			}
			: null,
		request: {
			endpoint: serializeReferenceString(config?.url ?? '', endpointArgs),
			method: config?.method ?? 'GET',
			header: keepsWrappedReferences ? config?.headers ?? {}
				: serializeHeaderReferences(config?.headers ?? {}, endpointArgs),
			body: keepsWrappedReferences ? buildPayloadData(readConfigBody(config), 'json', 'raw')
				: serializePayloadData(readConfigBody(config), endpointArgs, config?.bodyFormat, config?.bodyData),
		},
		...(response ? { response } : {}),
	};
};
