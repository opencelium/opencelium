import { buildBindingGraph } from '../../../../lens/buildBindingGraph';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../../../types/workflow.types';
import { normalizeReferenceColor } from '../../../../utils/graph.referenceColors';
import { resolveMethodIdentities } from '../../legacyConnectionBuilder';
import { parseEnhancementArg } from '../../utils/parseEnhancementArg';

export type ResponseUsageTarget = 'body' | 'header' | 'url' | 'condition';

/** One place a later step reads a field of this step's response body. */
export type ResponseUsage = {
	/** The path read, without its `$.` root: `[i].name`, `data.items[*]`, '' for the whole body. */
	field: string;
	consumerNodeId: string;
	consumerLabel: string;
	consumerColor: string;
	target: ResponseUsageTarget;
	/** The field filled, for a body or header target: `role`, `Authorization`. */
	targetPath: string;
	isScript: boolean;
};

// Unanchored, as in collectValueReferences: a URL or condition holds references among other text.
const REFERENCE_RE = /#[A-Fa-f0-9]{6}\.\(response\)\.body(?:\.[^\s;"'{}%]*)?/g;

const readReferences = (value: unknown): string[] => {
	if (typeof value === 'string') return value.match(REFERENCE_RE) ?? [];
	if (Array.isArray(value)) return value.flatMap(readReferences);
	if (value && typeof value === 'object') return Object.values(value as Record<string, unknown>).flatMap(readReferences);
	return [];
};

const stripRoot = (path: string) => path.replace(/^\$\.?/, '');

/**
 * Every reference into `providerNodeId`'s response body. Body and header links
 * come from the binding graph, which also resolves which step a colour means;
 * URL and If/Loop references are not field bindings and are matched by colour,
 * which names one method instance.
 */
export const collectResponseUsages = (nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[],
	fieldBindings: readonly unknown[] | undefined, providerNodeId: string): ResponseUsage[] => {
	const identities = resolveMethodIdentities(nodes);
	const colorOf = new Map(identities.map((method) => [method.id, normalizeReferenceColor(method.color)]));
	const providerColor = colorOf.get(providerNodeId);
	if (!providerColor) return [];
	// An If or Loop's subtitle is its whole expression; its title names it.
	const labelOf = (node: WorkflowNodeModel) => (node.data.conditionConfig ? node.data.title : node.data.subtitle)
		|| node.data.title || node.id;
	const nodeById = new Map(nodes.map((node) => [node.id, node]));

	const usages: ResponseUsage[] = buildBindingGraph(nodes, edges, fieldBindings).bindings
		.filter(({ provider, consumer, invalidReason }) => !invalidReason && provider.nodeId === providerNodeId
			&& provider.direction === 'response' && provider.messageProperty === 'body' && !!consumer.nodeId
			&& (consumer.messageProperty === 'body' || consumer.messageProperty === 'header'))
		.map(({ provider, consumer, isScript }) => {
			const consumerNode = nodeById.get(consumer.nodeId ?? '');
			return {
				field: stripRoot(provider.field),
				consumerNodeId: consumer.nodeId ?? '',
				consumerLabel: consumerNode ? labelOf(consumerNode) : consumer.label ?? '',
				consumerColor: consumer.color,
				target: consumer.messageProperty as 'body' | 'header',
				targetPath: stripRoot(consumer.field),
				isScript,
			};
		});

	nodes.forEach((node) => {
		const sources: [ResponseUsageTarget, unknown][] = node.data.conditionConfig
			? [['condition', node.data.conditionConfig.expression]]
			: node.data.methodConfig ? [['url', [node.data.methodConfig.url, node.data.methodConfig.queryParams]]] : [];
		sources.forEach(([target, value]) => {
			const seen = new Set<string>();
			readReferences(value).forEach((reference) => {
				const parsed = parseEnhancementArg(reference);
				if (!parsed || normalizeReferenceColor(parsed.color) !== providerColor || seen.has(parsed.path)) return;
				seen.add(parsed.path);
				usages.push({ field: stripRoot(parsed.path), consumerNodeId: node.id, consumerLabel: labelOf(node),
					consumerColor: colorOf.get(node.id) ?? '', target, targetPath: '', isScript: false });
			});
		});
	});
	return usages;
};

/**
 * A path as comparable segments: any array accessor (`[0]`, `[-1]`, `[*]`,
 * `[i]`) is one item, quoted keys read as plain keys, and tail operators
 * (`length()`, `['*']~`, `[i]~`) stand for the field they are applied to.
 */
export const pathSegments = (path: string): string[] => {
	const tokens = stripRoot(path)
		.replace(/\.length\(\)$|^length\(\)$/, '')
		.replace(/\[[^\]]*\]~$/, '')
		.match(/\['(?:[^'\\]|\\.)*'\]|\[[^\]]*\]|[^.[\]]+/g) ?? [];
	return tokens.map((token) => {
		if (token.startsWith("['")) return token.slice(2, -2);
		if (token.startsWith('[')) return '[]';
		return token;
	});
};

/** Whether a reference reads exactly this field; `*` stands for any one key. */
export const isSameField = (fieldSegments: string[], referenceSegments: string[]) =>
	fieldSegments.length === referenceSegments.length
	&& referenceSegments.every((segment, index) => segment === fieldSegments[index]
		|| (segment === '*' && fieldSegments[index] !== '[]'));
