import type { Connection, MethodWithId } from '../../../../types/connection';
import { getBodySelectionValue, mergeReferenceValue, setBodySelectionValue } from '../../body-editor/bodyValue';
import { removeDeletedRequestBindings, updateRequestFieldBindings } from '../../body-editor/bodyBindingMutations';
import { buildBodyFieldRows, canBecomeFieldLink, type BodyFieldRow } from '../../body-editor/fields-view/bodyFieldRows';
import { getReferenceMethods } from '../../body-editor/LegacyBodyReferenceGenerator/legacyBodyReferenceGenerator.utils';
import { buildFieldPath, loopIteratorsByArray } from '../../body-editor/focus-view/sourceFields';
import { buildReferenceValue } from '../../body-editor/requestReferenceOptions';
import { extractWorkflowMethodConfig } from '../../legacyAdapter';
import { updateMethodPayload } from '../../../../store/connection/connectionMethodUpdates';

export type LinkProperty = 'body' | 'header';

/** A later step that can read the response, with its request fields (those that can take a link: canTakeLink). */
export type LinkTargetStep = {
	method: MethodWithId;
	/** The loops around this step, which decide how the response's arrays are read from it. */
	iterators: Map<string, string>;
	fields: { property: LinkProperty; rows: BodyFieldRow[] }[];
};

const requestSource = (method: MethodWithId, property: LinkProperty): Record<string, unknown> =>
	((property === 'body' ? method.request.body?.fields : method.request.header) ?? {}) as Record<string, unknown>;

/** A value typed in, none yet, or links to add to — what the body view lets a link go into. */
export const canTakeLink = (row: BodyFieldRow) => canBecomeFieldLink(row) || row.value.kind === 'references';

/**
 * Every step whose reference picker offers `providerId` — the steps after it,
 * in its scope — with the body and header fields that can take a link.
 */
export const buildLinkTargets = (connection: Connection, providerId: string): LinkTargetStep[] =>
	connection.fromConnector.method
		.filter((method) => method.id !== providerId
			&& getReferenceMethods(connection, method).some((source) => source.id === providerId))
		.map((method) => ({
			method,
			iterators: loopIteratorsByArray(connection, method),
			fields: (['body', 'header'] as const).map((property) => ({ property,
				rows: buildBodyFieldRows(requestSource(method, property)) })),
		}));

/** The reference to `segments` of the provider's response, as read from `target`. */
export const linkReference = (providerColor: string, segments: string[], target: LinkTargetStep) =>
	buildReferenceValue(providerColor, 'body', buildFieldPath(segments, providerColor, target.iterators));

/**
 * The target step's config and the workflow's field bindings with `reference`
 * linked into one of its fields — the same steps the body editor's commit
 * takes, so the saved workflow cannot tell the two apart.
 */
export const writeFieldLink = (connection: Connection, targetId: string, property: LinkProperty,
	row: Pick<BodyFieldRow, 'namespace' | 'name'>, reference: string) => {
	const method = connection.fromConnector.method.find((item) => item.id === targetId);
	if (!method) return null;
	const source = requestSource(method, property);
	const selection = { namespace: row.namespace, name: row.name, value: undefined, pathLabel: '' };
	const current = getBodySelectionValue(source, selection);
	const nextValue = mergeReferenceValue(current, reference);
	const updated = setBodySelectionValue(source, { ...selection, value: current }, nextValue);
	const withValue = updateMethodPayload(connection, method.id, updated, property);
	const withBinding = updateRequestFieldBindings(withValue, method.color, property,
		{ namespace: row.namespace, name: row.name, newValue: nextValue });
	const next = removeDeletedRequestBindings(withBinding, method.color, property, updated);
	const config = extractWorkflowMethodConfig(next, method.id);
	return config ? { config, fieldBindings: next.fieldBindings } : null;
};
