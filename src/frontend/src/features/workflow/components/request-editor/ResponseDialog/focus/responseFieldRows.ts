import { isSameField, pathSegments, type ResponseUsage } from './responseUsages';

/** One field of a step's sample response, with the places that read it. */
export type ResponseFieldRow = {
	/** Segments joined, unique per row; '' for the whole body. */
	key: string;
	/** As the row shows it: the key, `$` for the whole body, or the path read for a missing field. */
	label: string;
	depth: number;
	kind: 'object' | 'array' | 'value';
	/** The sample's value, for a value row. */
	example: string;
	usages: ResponseUsage[];
	/** Read by a later step, but not in the sample: a renamed field, or a typo. */
	isMissing: boolean;
	/** The field's path as segments (`[]` for an array's items), what a new link is built from; null for a missing field. */
	segments: string[] | null;
};

type Draft = Omit<ResponseFieldRow, 'usages' | 'isMissing' | 'segments'> & { segments: string[] };

const kindOf = (value: unknown): ResponseFieldRow['kind'] =>
	Array.isArray(value) ? 'array' : value && typeof value === 'object' ? 'object' : 'value';

const exampleOf = (value: unknown) => kindOf(value) === 'value' && value !== null && value !== undefined ? String(value) : '';

// Reading an array's items (`[*]`, `[0]`, `[i]`) uses that array, whose row stands for them.
const withoutItemAccess = (segments: string[]) =>
	segments[segments.length - 1] === '[]' ? segments.slice(0, -1) : segments;

// An array's row stands at the array's own path; its items' fields sit under `[]`,
// walked through the first item as the reference pickers do.
const walkSample = (sample: unknown): Draft[] => {
	const drafts: Draft[] = [];
	const visitItems = (array: unknown[], segments: string[]) => {
		const [first] = array;
		if (first && typeof first === 'object' && !Array.isArray(first)) visitObject(first, [...segments, '[]']);
	};
	const visitObject = (value: object, segments: string[]) => Object.entries(value).forEach(([key, child]) => {
		const path = [...segments, key];
		drafts.push({ key: path.join('.'), label: key, depth: path.filter((segment) => segment !== '[]').length - 1,
			kind: kindOf(child), example: exampleOf(child), segments: path });
		if (Array.isArray(child)) visitItems(child, path);
		else if (child && typeof child === 'object') visitObject(child, path);
	});
	if (Array.isArray(sample)) visitItems(sample, []);
	else if (sample && typeof sample === 'object') visitObject(sample, []);
	return drafts;
};

/**
 * The sample response as rows, each with the later steps reading it, plus a row
 * for every read path the sample does not have — so nothing a later step
 * depends on goes unseen.
 */
export const buildResponseFieldRows = (sample: unknown, usages: ResponseUsage[]): ResponseFieldRow[] => {
	const drafts = walkSample(sample);
	const placed = new Set<ResponseUsage>();
	const rows: ResponseFieldRow[] = drafts.map((draft) => {
		const reading = usages.filter((usage) => isSameField(draft.segments, withoutItemAccess(pathSegments(usage.field))));
		reading.forEach((usage) => placed.add(usage));
		return { ...draft, usages: reading, isMissing: false };
	});
	const wholeBody = usages.filter((usage) => !placed.has(usage) && withoutItemAccess(pathSegments(usage.field)).length === 0);
	wholeBody.forEach((usage) => placed.add(usage));
	const missing = new Map<string, ResponseUsage[]>();
	usages.filter((usage) => !placed.has(usage)).forEach((usage) =>
		missing.set(usage.field, [...(missing.get(usage.field) ?? []), usage]));
	return [
		...(wholeBody.length ? [{ key: '', label: '$', depth: 0, kind: kindOf(sample), example: '', usages: wholeBody,
			isMissing: false, segments: [] }] : []),
		...rows,
		...[...missing].map(([field, reading]) => ({ key: `missing:${field}`, label: field, depth: 0, kind: 'value' as const,
			example: '', usages: reading, isMissing: true, segments: null })),
	];
};
