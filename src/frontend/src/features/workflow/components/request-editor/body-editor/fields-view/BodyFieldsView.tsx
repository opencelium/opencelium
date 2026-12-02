import { useMemo, useState } from 'react';
import { Empty } from '@shared/ui/primitives/Empty';
import { useMethodContext } from '../../../../providers/MethodContext';
import { useRequestObjectEditor } from '../../shared/useRequestObjectEditor';
import ReferenceEnhancement from '../../enhancement/Enhancement/Enhancement';
import { findRequestEnhancement } from '../bodyBinding';
import { getBindingArguments, isDirectReferenceEnhancement } from '../bodyReference';
import { InlineBodyReferenceEditor, setLastBodyReferenceTriggerRect } from '../InlineBodyReferenceEditor/InlineBodyReferenceEditor';
import { buildBodyFieldRows, canBecomeFieldLink, keepLinkedRows, type BodyFieldRow } from './bodyFieldRows';
import { BodyFieldRowView } from './BodyFieldRowView';
import './bodyFields.css';

type Props = {
	source: Record<string, unknown>;
	/** The body by default; the header list reuses the same rows. */
	messageProperty?: 'body' | 'header';
	readOnly?: boolean;
	/** Shown when there is nothing to list. */
	emptyText: string;
	/** Lists only the field links, under the objects they sit in. */
	isLinkedOnly?: boolean;
	/** Removes a top-level field; given only where fields are removed from the list (headers). */
	onDeleteField?: (name: string) => void;
};

/**
 * The request body as a list of fields: what each one is set to, field links as
 * chips naming their method, and the field's transformation opening right under
 * it. Edits go through the same editor state as the JSON view, so the two stay
 * one editor shown two ways.
 */
export function BodyFieldsView({ source, messageProperty = 'body', readOnly, emptyText, isLinkedOnly,
	onDeleteField }: Props) {
	const { method } = useMethodContext();
	const editor = useRequestObjectEditor({ messageProperty, source });
	const allRows = useMemo(() => buildBodyFieldRows(source), [source]);
	const rows = useMemo(() => isLinkedOnly ? keepLinkedRows(allRows) : allRows, [allRows, isLinkedOnly]);
	const [selectedKey, setSelectedKey] = useState<string | null>(null);
	const [openKey, setOpenKey] = useState<string | null>(null);
	const [isPlaygroundOpen, setPlaygroundOpen] = useState(false);
	const referenceId = `${method.id}_body_fields_reference`;

	if (!rows.length) return <Empty description={emptyText} />;

	const select = (row: BodyFieldRow) => {
		setSelectedKey(row.key);
		if (row.value.kind !== 'object' && row.value.kind !== 'array') {
			editor.selectField(row.namespace, row.name, row.raw);
		}
	};
	const pickFieldLink = (row: BodyFieldRow, trigger: HTMLElement) => {
		select(row);
		const rect = trigger.getBoundingClientRect();
		const list = trigger.closest('.bodyFieldList')?.getBoundingClientRect();
		// Only the right edge binds: a docked list can be narrower than the picker, which may then reach left past it.
		setLastBodyReferenceTriggerRect({ left: rect.left, top: rect.top, width: rect.width, height: rect.height,
			containerRight: list?.right });
		editor.setIsReferenceOpen(true);
	};

	return <div className='bodyFieldList' data-testid={`workflow-${messageProperty}-fields`}>
		{rows.map((row) => {
			const canTransform = row.value.kind === 'references'
				&& getBindingArguments(typeof row.raw === 'string' ? row.raw : '').length > 0;
			const enhancement = canTransform ? findRequestEnhancement(editor.connection, method.color,
				row.namespace, row.name, messageProperty, row.raw) : undefined;
			const isOpen = openKey === row.key && selectedKey === row.key;
			return <BodyFieldRowView key={row.key} row={row} readOnly={readOnly}
				isSelected={selectedKey === row.key}
				transformation={canTransform ? { hasScript: !!enhancement && !isDirectReferenceEnhancement(enhancement) } : null}
				isTransformationOpen={isOpen}
				onSelect={() => select(row)}
				onToggleTransformation={() => {
					select(row);
					setOpenKey((current) => current === row.key && selectedKey === row.key ? null : row.key);
				}}
				onCommitText={(text) => editor.updateSelectionValue(text)}
				isTextQuoted={messageProperty === 'body'}
				onDelete={onDeleteField && row.depth === 0 ? () => onDeleteField(row.name) : undefined}
				onUseFieldLink={messageProperty === 'body' && editor.connection && canBecomeFieldLink(row)
					? (trigger) => pickFieldLink(row, trigger) : undefined}>
				{isOpen && <div className='bodyFieldTransformation' data-testid='workflow-body-field-transformation-panel'>
					<ReferenceEnhancement isPlaygroundOpen={isPlaygroundOpen} onPlaygroundOpenChange={setPlaygroundOpen}
						readOnly={readOnly} enhancement={editor.currentEnhancement} directReference={editor.directReference}
						onCreateEnhancement={editor.createEnhancement} onDeleteEnhancement={editor.deleteEnhancement} />
				</div>}
			</BodyFieldRowView>;
		})}
		{editor.connection && editor.isReferenceOpen && <InlineBodyReferenceEditor referenceId={referenceId}
			connection={editor.connection} currentMethod={editor.method}
			submitEdit={() => {
				const reference = document.getElementById(referenceId)?.innerText;
				if (reference) editor.insertReference(reference);
			}}
			onClose={() => editor.setIsReferenceOpen(false)} />}
	</div>;
}
