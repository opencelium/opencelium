import { findGlobalReferences, getStrayIterators } from '@entities/globalVariable/lib/globalReference';
import { buildWorkflowIndexes } from '../api/connectionPayload';
import { ITERATOR_NAMES } from '../components/request-editor/body-editor/requestReferenceOptions';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../types/workflow.types';
import type { InvalidReference } from './graph.dragDrop.types';
import { collectFullReferences, collectReferenceColors, normalizeReferenceColor,
	referenceColorOf } from './graph.referenceColors';
import { isMethodNodeType } from './methodNodeTypes';

const ITERATOR_RE = /\[([A-Za-z_]\w*)\]/g;

const isConsumer = (node: WorkflowNodeModel) => isMethodNodeType(node.type)
	|| node.type === 'if' || node.type === 'loop';

const collectIteratorUses = (value: unknown, uses: Map<string, Set<string>>, skipEnhancement: boolean) =>
	collectFullReferences(value, skipEnhancement).forEach((reference) => {
		const color = referenceColorOf(reference);
		for (const [, iterator] of reference.matchAll(ITERATOR_RE)) {
			uses.set(iterator, new Set([...(uses.get(iterator) ?? []), color]));
		}
	});

type FieldBinding = { enhancement?: { args?: Record<string, unknown> } };

/**
 * The iterators of the loops around each step, by its tree index. A loop is not around its own
 * source. A loop without a stored iterator gets the one the condition dialog gives it: the name
 * for its depth.
 */
const buildIteratorScope = (nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[]) => {
	const indexes = buildWorkflowIndexes(nodes, edges);
	const loopIndexes = nodes.filter((node) => node.type === 'loop').flatMap((node) => {
		const index = indexes.get(node.id);
		return index ? [{ node, index }] : [];
	});
	const isAround = (loopIndex: string, nodeIndex: string) => nodeIndex.startsWith(`${loopIndex}_`);
	const loops = loopIndexes.map(({ node, index }) => ({ index, iterator: node.data.conditionConfig?.iterator
		|| ITERATOR_NAMES[loopIndexes.filter((other) => isAround(other.index, index)).length] }));
	const iteratorsInScope = (nodeIndex: string) => new Set(loops
		.filter((loop) => isAround(loop.index, nodeIndex))
		.map((loop) => loop.iterator));
	return { indexes, iteratorsInScope };
};

const bindingsByConsumer = (fieldBindings: unknown[] | undefined) => {
	const byColor = new Map<string, FieldBinding[]>();
	(Array.isArray(fieldBindings) ? fieldBindings as FieldBinding[] : []).forEach((binding) => {
		const color = [...collectReferenceColors(binding?.enhancement?.args?.RESULT_VAR ?? '')][0];
		if (color) byColor.set(color, [...(byColor.get(color) ?? []), binding]);
	});
	return byColor;
};

const argsOf = (binding: FieldBinding) => Object.fromEntries(
	Object.entries(binding.enhancement?.args ?? {}).filter(([key]) => key !== 'RESULT_VAR'));

/**
 * A `[i]` in a reference path reads the current element of the loop whose
 * iterator is `i`, so it only resolves while the consumer sits inside that
 * loop. Colour-based validation cannot see this: the provider is still before
 * the consumer after it leaves the loop, only the iterator is gone.
 */
export const findOutOfScopeIteratorReferences = (
	nodes: WorkflowNodeModel[],
	edges: WorkflowEdgeModel[],
	consumerNodeIds: Set<string>,
	fieldBindings?: unknown[],
): InvalidReference[] => {
	const { indexes, iteratorsInScope } = buildIteratorScope(nodes, edges);
	const bindingsByConsumerColor = bindingsByConsumer(fieldBindings);

	return nodes.flatMap((node) => {
		const nodeIndex = indexes.get(node.id);
		if (!consumerNodeIds.has(node.id) || !isConsumer(node) || !nodeIndex) return [];
		const uses = new Map<string, Set<string>>();
		collectIteratorUses(node.data, uses, true);
		(bindingsByConsumerColor.get(normalizeReferenceColor(node.data.color)) ?? [])
			.forEach((binding) => collectIteratorUses(argsOf(binding), uses, false));
		const inScope = iteratorsInScope(nodeIndex);
		return [...uses]
			.filter(([iterator]) => !inScope.has(iterator))
			.flatMap(([iterator, colors]) => [...colors]
				.map((sourceColor) => ({ consumerNodeId: node.id, sourceColor, iterator })));
	});
};

const collectStrings = (value: unknown, into: string[] = []): string[] => {
	if (typeof value === 'string') into.push(value);
	else if (Array.isArray(value)) value.forEach((item) => collectStrings(item, into));
	else if (value && typeof value === 'object') Object.values(value).forEach((item) => collectStrings(item, into));
	return into;
};

/**
 * Per step, the iterators its global references name that no loop around it has, e.g. `[i]` in
 * `{{global.devices.new_devices[i]}}` outside loop `i`, or in loop `i`'s own source. A run cannot
 * fill them in. The condition dialog refuses such a path; this also finds one a workflow brought
 * in through an import, the JSON dialog or the API, in conditions, requests and transformations.
 */
export const findStrayGlobalIterators = (
	nodes: WorkflowNodeModel[],
	edges: WorkflowEdgeModel[],
	fieldBindings?: unknown[],
): Map<string, string[]> => {
	const { indexes, iteratorsInScope } = buildIteratorScope(nodes, edges);
	const bindingsByConsumerColor = bindingsByConsumer(fieldBindings);
	const result = new Map<string, string[]>();
	nodes.forEach((node) => {
		const nodeIndex = indexes.get(node.id);
		if (!isConsumer(node) || !nodeIndex) return;
		const inScope = [...iteratorsInScope(nodeIndex)];
		const texts = collectStrings([node.data.methodConfig, node.data.conditionConfig?.expression,
			...(bindingsByConsumerColor.get(normalizeReferenceColor(node.data.color)) ?? []).map(argsOf)]);
		const stray = new Set(texts.flatMap((text) => findGlobalReferences(text)
			.flatMap((reference) => getStrayIterators(reference.raw, inScope))));
		if (stray.size) result.set(node.id, [...stray].sort());
	});
	return result;
};
