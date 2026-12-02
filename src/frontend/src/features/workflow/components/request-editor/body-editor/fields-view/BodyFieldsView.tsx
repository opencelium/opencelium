import { useState } from 'react';
import { Empty } from '@shared/ui/primitives/Empty';
import ReferenceEnhancement from '../../enhancement/Enhancement/Enhancement';
import { InlineBodyReferenceEditor } from '../InlineBodyReferenceEditor/InlineBodyReferenceEditor';
import { canBecomeFieldLink } from './bodyFieldRows';
import { BodyFieldRowView } from './BodyFieldRowView';
import { useBodyFieldList, type BodyFieldList } from './useBodyFieldList';
import './bodyFields.css';

type ViewProps = {
	list: BodyFieldList;
	/** The body by default; the header list reuses the same rows. */
	messageProperty?: 'body' | 'header';
	readOnly?: boolean;
	/** Shown when there is nothing to list. */
	emptyText: string;
	/** Removes a top-level field; given only where fields are removed from the list (headers). */
	onDeleteField?: (name: string) => void;
};

type Props = Omit<ViewProps, 'list'> & {
	source: Record<string, unknown>;
	/** Lists only the field links, under the objects they sit in. */
	isLinkedOnly?: boolean;
};

/** The rows of a field list whose state the caller holds (see useBodyFieldList). */
export function BodyFieldListView({ list, messageProperty = 'body', readOnly, emptyText, onDeleteField }: ViewProps) {
	const { editor, rows } = list;
	const [isPlaygroundOpen, setPlaygroundOpen] = useState(false);
	const referenceId = `${editor.method.id}_body_fields_reference`;

	if (!rows.length) return <Empty description={emptyText} />;

	return <div className='bodyFieldList' data-testid={`workflow-${messageProperty}-fields`}>
		{rows.map((row) => {
			const isOpen = list.isTransformationOpen(row);
			return <BodyFieldRowView key={row.key} row={row} readOnly={readOnly}
				isSelected={list.isSelected(row)}
				transformation={list.transformationOf(row)}
				isTransformationOpen={isOpen}
				onSelect={() => list.select(row)}
				onToggleTransformation={() => list.toggleTransformation(row)}
				onCommitText={(text) => editor.updateSelectionValue(text)}
				isTextQuoted={messageProperty === 'body'}
				onDelete={onDeleteField && row.depth === 0 ? () => onDeleteField(row.name) : undefined}
				onUseFieldLink={messageProperty === 'body' && list.canLink(row) && canBecomeFieldLink(row)
					? (trigger) => list.pickFieldLink(row, trigger) : undefined}
				onDropFieldLink={list.canLink(row) && !readOnly
					? (reference) => list.dropReference(row, reference) : undefined}>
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

/**
 * The request body as a list of fields: what each one is set to, field links as
 * chips naming their method, and the field's transformation opening right under
 * it. Edits go through the same editor state as the JSON view, so the two stay
 * one editor shown two ways.
 */
export function BodyFieldsView({ source, messageProperty = 'body', isLinkedOnly, ...props }: Props) {
	const list = useBodyFieldList({ source, messageProperty, isLinkedOnly });
	return <BodyFieldListView list={list} messageProperty={messageProperty} {...props} />;
}
