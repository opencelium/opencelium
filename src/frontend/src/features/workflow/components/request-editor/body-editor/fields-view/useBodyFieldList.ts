import { useMemo, useState } from 'react';
import { useMethodContext } from '../../../../providers/MethodContext';
import { useRequestObjectEditor } from '../../shared/useRequestObjectEditor';
import { findRequestEnhancement } from '../bodyBinding';
import { getBindingArguments, isDirectReferenceEnhancement } from '../bodyReference';
import { setLastBodyReferenceTriggerRect } from '../InlineBodyReferenceEditor/InlineBodyReferenceEditor';
import { buildBodyFieldRows, canBecomeFieldLink, keepLinkedRows, type BodyFieldRow } from './bodyFieldRows';

type Args = {
	source: Record<string, unknown>;
	messageProperty: 'body' | 'header';
	/** Lists only the field links, under the objects they sit in. */
	isLinkedOnly?: boolean;
	/** The selected field's transformation shows beside the list (focus mode), not opened under its row. */
	isTransformationAside?: boolean;
	/** Field links can be dropped or picked in; by default only in the body (headers take theirs in focus mode). */
	canLinkFields?: boolean;
};

const canTransform = (row: BodyFieldRow) => row.value.kind === 'references'
	&& getBindingArguments(typeof row.raw === 'string' ? row.raw : '').length > 0;

/**
 * The state of a request's field list — its rows, the selected one, whose
 * transformation is open, and the ways a field link gets in — kept apart from
 * its rendering so focus mode can lay the same list out in columns.
 */
export function useBodyFieldList({ source, messageProperty, isLinkedOnly, isTransformationAside,
	canLinkFields = messageProperty === 'body' }: Args) {
	const { method } = useMethodContext();
	const editor = useRequestObjectEditor({ messageProperty, source });
	const allRows = useMemo(() => buildBodyFieldRows(source), [source]);
	const rows = useMemo(() => isLinkedOnly ? keepLinkedRows(allRows) : allRows, [allRows, isLinkedOnly]);
	const [selectedKey, setSelectedKey] = useState<string | null>(null);
	const [openKey, setOpenKey] = useState<string | null>(null);
	const selectedRow = rows.find((row) => row.key === selectedKey) ?? null;

	const select = (row: BodyFieldRow) => {
		setSelectedKey(row.key);
		if (row.value.kind !== 'object' && row.value.kind !== 'array') {
			editor.selectField(row.namespace, row.name, row.raw);
		}
	};
	/** A body value that can take a field link: one typed in, none yet, or links to add to. */
	const canLink = (row: BodyFieldRow) => canLinkFields && !!editor.connection
		&& (canBecomeFieldLink(row) || row.value.kind === 'references');
	const dropReference = (row: BodyFieldRow, reference: string) => {
		setSelectedKey(row.key);
		editor.dropReference(row.namespace, row.name, reference);
	};

	return {
		editor,
		rows,
		selectedRow,
		isSelected: (row: BodyFieldRow) => row.key === selectedKey,
		select,
		canLink,
		dropReference,
		/** Links the selected field; null while no field that can take one is selected. */
		pickReference: selectedRow && canLink(selectedRow)
			? (reference: string) => dropReference(selectedRow, reference) : null,
		transformationOf: (row: BodyFieldRow) => {
			if (!canTransform(row)) return null;
			const enhancement = findRequestEnhancement(editor.connection, method.color, row.namespace, row.name,
				messageProperty, row.raw);
			return { hasScript: !!enhancement && !isDirectReferenceEnhancement(enhancement) };
		},
		canTransform,
		isTransformationOpen: (row: BodyFieldRow) => !isTransformationAside
			&& openKey === row.key && selectedKey === row.key,
		toggleTransformation: (row: BodyFieldRow) => {
			select(row);
			setOpenKey((current) => current === row.key && selectedKey === row.key ? null : row.key);
		},
		/** Opens the reference picker under `trigger` to link `row`. */
		pickFieldLink: (row: BodyFieldRow, trigger: HTMLElement) => {
			select(row);
			const rect = trigger.getBoundingClientRect();
			const list = trigger.closest('.bodyFieldList')?.getBoundingClientRect();
			// Only the right edge binds: a docked list can be narrower than the picker, which may then reach left past it.
			setLastBodyReferenceTriggerRect({ left: rect.left, top: rect.top, width: rect.width, height: rect.height,
				containerRight: list?.right });
			editor.setIsReferenceOpen(true);
		},
	};
}

export type BodyFieldList = ReturnType<typeof useBodyFieldList>;
