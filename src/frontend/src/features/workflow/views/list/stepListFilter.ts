import type { StepListRow } from './getStepListColumns';

export type StepListFilter = { query: string; isLinkedOnly: boolean };

/** Matches the query against everything a row shows as text: name, condition, system, method and URL. */
export const filterStepRows = (rows: StepListRow[], filter: StepListFilter, nameOf: (row: StepListRow) => string) => {
	const query = filter.query.trim().toLowerCase();
	return rows.filter((row) => {
		if (filter.isLinkedOnly && !(row.summary?.receives || row.summary?.provides)) return false;
		if (!query) return true;
		return [nameOf(row), row.system.label, row.step.verb ?? '', row.step.url ?? '']
			.some((text) => text.toLowerCase().includes(query));
	});
};
