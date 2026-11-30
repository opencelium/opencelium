import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import type { VersionDiffStatus } from '../workflowView.types';

const isEmptyObject = (value: unknown) =>
	!!value && typeof value === 'object' && !Array.isArray(value) && Object.keys(value).length === 0;

// Key order is not meaningful in a saved config, and the loaded version is mapped
// by a different path than the live canvas (one leaves an unused part undefined
// where the other sets `{}`) — so compare canonical JSON without either.
const canonical = (value: unknown): unknown => {
	if (Array.isArray(value)) return value.map(canonical);
	if (value && typeof value === 'object') {
		return Object.fromEntries(Object.entries(value as Record<string, unknown>)
			.filter(([, entry]) => entry !== undefined && !isEmptyObject(entry))
			.sort(([left], [right]) => left.localeCompare(right))
			.map(([key, entry]) => [key, canonical(entry)]));
	}
	return value;
};

/** What the backend runs for this step — positions, selection and UI flags excluded. */
const behaviourOf = (node: WorkflowNodeModel) => {
	const { data } = node;
	// The live canvas hydrates each method's sample response from its invoker; a
	// loaded version does not, and that is not a change the user made.
	const methodConfig = data.methodConfig ? { ...data.methodConfig, response: undefined } : undefined;
	return JSON.stringify(canonical({
		label: data.subtitle || data.title,
		connectorId: data.connector?.connectorId,
		methodConfig,
		condition: data.conditionConfig?.expression,
		iterator: data.conditionConfig?.iterator,
		notification: data.notification,
		dataAggregator: data.dataAggregator ?? null,
		globalWrites: data.globalWrites,
		jump: data.jump,
	}));
};

const isStep = (node: WorkflowNodeModel) => node.type !== 'comment' && node.type !== 'start';

export type VersionDiff = {
	statusById: Map<string, VersionDiffStatus>;
	/** Steps only the older version has, for the view to draw as ghosts. */
	removed: WorkflowNodeModel[];
	/** The older version's edges into and out of those steps, so a ghost still shows where it sat. */
	removedEdges: WorkflowEdgeModel[];
};

/** Node ids are persisted with the connection, so a step is the same step across versions. */
export const diffWorkflowVersions = (current: WorkflowNodeModel[], base: WorkflowNodeModel[],
	baseEdges: WorkflowEdgeModel[] = []): VersionDiff => {
	const baseById = new Map(base.filter(isStep).map((node) => [node.id, node]));
	const currentIds = new Set(current.map((node) => node.id));
	const statusById = new Map<string, VersionDiffStatus>();

	current.filter(isStep).forEach((node) => {
		const previous = baseById.get(node.id);
		if (!previous) statusById.set(node.id, 'added');
		else if (behaviourOf(previous) !== behaviourOf(node)) statusById.set(node.id, 'changed');
	});
	const removed = [...baseById.values()].filter((node) => !currentIds.has(node.id));
	removed.forEach((node) => statusById.set(node.id, 'removed'));
	const removedIds = new Set(removed.map((node) => node.id));
	const removedEdges = baseEdges.filter((edge) => !edge.data?.joint
		&& (removedIds.has(edge.source) || removedIds.has(edge.target)));
	return { statusById, removed, removedEdges };
};
