import { useMemo, useState } from 'react';
import { Empty } from '@shared/ui/primitives/Empty';
import { useMethodContext } from '../../../../providers/MethodContext';
import { useRequestObjectEditor } from '../../shared/useRequestObjectEditor';
import ReferenceEnhancement from '../../enhancement/Enhancement/Enhancement';
import { findRequestEnhancement } from '../bodyBinding';
import { getBindingArguments, isDirectReferenceEnhancement } from '../bodyReference';
import { buildBodyFieldRows } from './bodyFieldRows';
import { BodyFieldRowView } from './BodyFieldRowView';
import './bodyFields.css';

type Props = {
	source: Record<string, unknown>;
	/** The body by default; the header list reuses the same rows. */
	messageProperty?: 'body' | 'header';
	readOnly?: boolean;
	/** Shown when there is nothing to list. */
	emptyText: string;
	/** Removes a top-level field; given only where fields are removed from the list (headers). */
	onDeleteField?: (name: string) => void;
};

/**
 * The request body as a list of fields: what each one is set to, field links as
 * chips naming their method, and the field's transformation opening right under
 * it. Edits go through the same editor state as the JSON view, so the two stay
 * one editor shown two ways.
 */
export function BodyFieldsView({ source, messageProperty = 'body', readOnly, emptyText, onDeleteField }: Props) {
	const { method } = useMethodContext();
	const editor = useRequestObjectEditor({ messageProperty, source });
	const rows = useMemo(() => buildBodyFieldRows(source), [source]);
	const [selectedKey, setSelectedKey] = useState<string | null>(null);
	const [openKey, setOpenKey] = useState<string | null>(null);
	const [isPlaygroundOpen, setPlaygroundOpen] = useState(false);

	if (!rows.length) return <Empty description={emptyText} />;

	return <div className='bodyFieldList' data-testid={`workflow-${messageProperty}-fields`}>
		{rows.map((row) => {
			const select = () => {
				setSelectedKey(row.key);
				if (row.value.kind !== 'object' && row.value.kind !== 'array') {
					editor.selectField(row.namespace, row.name, row.raw);
				}
			};
			const canTransform = row.value.kind === 'references'
				&& getBindingArguments(typeof row.raw === 'string' ? row.raw : '').length > 0;
			const enhancement = canTransform ? findRequestEnhancement(editor.connection, method.color,
				row.namespace, row.name, messageProperty, row.raw) : undefined;
			const isOpen = openKey === row.key && selectedKey === row.key;
			return <BodyFieldRowView key={row.key} row={row} readOnly={readOnly}
				isSelected={selectedKey === row.key}
				transformation={canTransform ? { hasScript: !!enhancement && !isDirectReferenceEnhancement(enhancement) } : null}
				isTransformationOpen={isOpen}
				onSelect={select}
				onToggleTransformation={() => {
					select();
					setOpenKey((current) => current === row.key && selectedKey === row.key ? null : row.key);
				}}
				onCommitText={(text) => editor.updateSelectionValue(text)}
				isTextQuoted={messageProperty === 'body'}
				onDelete={onDeleteField && row.depth === 0 ? () => onDeleteField(row.name) : undefined}>
				{isOpen && <div className='bodyFieldTransformation' data-testid='workflow-body-field-transformation-panel'>
					<ReferenceEnhancement isPlaygroundOpen={isPlaygroundOpen} onPlaygroundOpenChange={setPlaygroundOpen}
						readOnly={readOnly} enhancement={editor.currentEnhancement} directReference={editor.directReference}
						onCreateEnhancement={editor.createEnhancement} onDeleteEnhancement={editor.deleteEnhancement} />
				</div>}
			</BodyFieldRowView>;
		})}
	</div>;
}
