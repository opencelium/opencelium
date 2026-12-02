import type { Connection, MethodWithId } from '../../../../types/connection';
import { normalizeReferenceColor } from '../../../../utils/graph.referenceColors';
import { appendPath, buildReferenceValue } from '../requestReferenceOptions';

/** One field of an earlier step's response, as it can be linked into this step. */
export type SourceField = {
	/** The path as a field link writes it: `$.data[i].id`. */
	path: string;
	/** The path without its `$.` root, as the list shows it. */
	label: string;
	/** The sample's value, when the response declares one. */
	example: string;
	reference: string;
};

// `for {%#C77E7E.(response).body.$.[*]%}` — what a saved loop iterates.
const LOOP_SOURCE_RE = /#([0-9a-fA-F]{6})\.\(response\)\.body\.(\$[^%\s]*?)\[\*\]/;

const loopKey = (color: string, arrayPath: string) => `${normalizeReferenceColor(color)}|${arrayPath}`;

/**
 * The arrays the loops around `method` walk, each with that loop's iterator:
 * inside the loop a field of such an array reads the current item (`[i]`), not
 * the whole list. Only loops the method sits in count — the same ancestor rule
 * the reference pickers use (index prefix with a trailing `_`).
 */
export const loopIteratorsByArray = (connection: Connection, method: MethodWithId): Map<string, string> => {
	const index = String(method.index ?? '');
	const entries = (connection.fromConnector.operator ?? []).flatMap((operator) => {
		// The editor's connection carries the save payload's operators, which hold these two beyond the declared type.
		const { iterator, expression } = operator as { iterator?: unknown; expression?: unknown };
		if (operator.type !== 'loop' || typeof iterator !== 'string' || !iterator
			|| !index.startsWith(`${operator.index}_`)) return [];
		const match = LOOP_SOURCE_RE.exec(typeof expression === 'string' ? expression : '');
		if (!match) return [];
		const arrayPath = match[2].replace(/\.$/, '');
		return [[loopKey(`#${match[1]}`, arrayPath || '$'), iterator] as const];
	});
	return new Map(entries);
};

/** An array's item accessor as seen from inside the loops `iterators` came from: `[i]` if one walks it, `[*]` otherwise. */
const itemAccessor = (iterators: Map<string, string>, color: string, arrayPath: string) =>
	`[${iterators.get(loopKey(color, arrayPath)) ?? '*'}]`;

/**
 * The path a field link writes for a response field given as segments (`[]`
 * for an array's items), from a step inside the loops `iterators` came from.
 */
export const buildFieldPath = (segments: string[], color: string, iterators: Map<string, string>) =>
	segments.reduce((path, segment) => appendPath(path,
		segment === '[]' ? itemAccessor(iterators, color, path) : segment), '$');

const exampleOf = (value: unknown) =>
	value === null || value === undefined || typeof value === 'object' ? '' : String(value);

/**
 * Every leaf of a step's sample response, parents walked through their first
 * array item. An array a loop around the current step walks reads `[iterator]`;
 * any other reads `[*]` — all its items, as a list.
 */
export const buildSourceFields = (sample: unknown, color: string, iterators: Map<string, string>): SourceField[] => {
	const fields: SourceField[] = [];
	const add = (path: string, value: unknown) => fields.push({ path, label: path.replace(/^\$\.?/, '') || '$',
		example: exampleOf(value), reference: buildReferenceValue(color, 'body', path) });
	const walk = (value: unknown, path: string) => {
		if (Array.isArray(value)) {
			const itemPath = appendPath(path, itemAccessor(iterators, color, path));
			const [first] = value;
			if (first && typeof first === 'object') walk(first, itemPath);
			else add(itemPath, first);
			return;
		}
		if (value && typeof value === 'object') {
			Object.entries(value as Record<string, unknown>).forEach(([key, child]) => walk(child, appendPath(path, key)));
			return;
		}
		if (path !== '$') add(path, value);
	};
	walk(sample, '$');
	return fields;
};

export const matchesSourceFilter = (field: SourceField, term: string) =>
	!term || field.label.toLowerCase().includes(term.toLowerCase());
