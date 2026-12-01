import { getParsedReferences, isReferenceList, splitReferences } from '../bodyReference';

/** What a field holds, as the field list shows it. */
export type BodyFieldValue =
	| { kind: 'object'; count: number }
	| { kind: 'array'; count: number }
	| { kind: 'references'; references: string[] }
	/** A connector variable such as `{apikey}`, filled in from the connector at run time. */
	| { kind: 'variable'; name: string }
	| { kind: 'empty' }
	| { kind: 'text'; text: string }
	| { kind: 'literal'; text: string };

export type BodyFieldRow = {
	/** Unique per row: the path joined, so equal names at different depths stay apart. */
	key: string;
	namespace: string[];
	name: string;
	depth: number;
	raw: unknown;
	value: BodyFieldValue;
};

const VARIABLE_RE = /^\{[A-Za-z0-9_.-]+\}$/;

// isReferenceList is a type guard on `string`; read through a plain boolean so a
// string it rejects is still a string afterwards.
const holdsOnlyReferences = (value: string): boolean => isReferenceList(value);

export const classifyBodyValue = (raw: unknown): BodyFieldValue => {
	if (Array.isArray(raw)) return { kind: 'array', count: raw.length };
	if (raw && typeof raw === 'object') return { kind: 'object', count: Object.keys(raw).length };
	if (raw === '' || raw === undefined) return { kind: 'empty' };
	if (typeof raw !== 'string') return { kind: 'literal', text: String(raw) };
	if (holdsOnlyReferences(raw)) return { kind: 'references', references: splitReferences(raw) };
	if (VARIABLE_RE.test(raw.trim())) return { kind: 'variable', name: raw.trim() };
	return { kind: 'text', text: raw };
};

/**
 * The body as one row per field, parents before their children — the order the
 * JSON reads in. Array items are rows too, named by index, as the JSON editor
 * addresses them (namespace + name), so a row can be selected in its editor.
 */
export const buildBodyFieldRows = (source: unknown): BodyFieldRow[] => {
	const rows: BodyFieldRow[] = [];
	const walk = (value: unknown, namespace: string[], depth: number) => {
		const entries: [string, unknown][] = Array.isArray(value)
			? value.map((item, index) => [String(index), item])
			: value && typeof value === 'object' ? Object.entries(value as Record<string, unknown>) : [];
		entries.forEach(([name, raw]) => {
			rows.push({ key: [...namespace, name].join('\u0000'), namespace, name, depth, raw,
				value: classifyBodyValue(raw) });
			if (raw && typeof raw === 'object') walk(raw, [...namespace, name], depth + 1);
		});
	};
	walk(source, [], 0);
	return rows;
};

/** Fields reading from another step. A global is a value, not a field link, so it is not counted. */
export const countBodyFieldLinks = (rows: BodyFieldRow[]) =>
	rows.filter((row) => row.value.kind === 'references'
		&& getParsedReferences(typeof row.raw === 'string' ? row.raw : '').length > 0).length;
