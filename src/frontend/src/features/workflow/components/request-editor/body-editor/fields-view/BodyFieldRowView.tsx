import { useState, type CSSProperties, type DragEvent, type ReactNode } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { DeleteIconButton } from '@shared/ui/actions/DeleteIconButton';
import { Button } from '@shared/ui/primitives/Button';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Input } from '@shared/ui/primitives/Input';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { BodyFieldRow } from './bodyFieldRows';
import { BodyFieldValueView } from './BodyFieldValueView';
import { isFieldLinkDrag, readFieldLinkDrop } from '../focus-view/fieldLinkDrag';

type Props = {
	row: BodyFieldRow;
	isSelected: boolean;
	readOnly?: boolean;
	/** Set only for a field whose value names a method — the only kind a transformation can compute. */
	transformation: { hasScript: boolean } | null;
	isTransformationOpen: boolean;
	onSelect: () => void;
	onToggleTransformation: () => void;
	onCommitText: (text: string) => void;
	/** Header values read as they are sent, without the quotes a JSON string gets. */
	isTextQuoted?: boolean;
	/** Removes the field; given only where a field can be removed from the list (headers). */
	onDelete?: () => void;
	/** Replaces the value with a field link picked next to `trigger`; given only where the value can become one. */
	onUseFieldLink?: (trigger: HTMLElement) => void;
	/** Takes a field link dropped on the row; given only where the value can hold one. */
	onDropFieldLink?: (reference: string) => void;
	children?: ReactNode;
};

/** One field: name, value and its transformation toggle; plain text is edited in place once selected. */
export function BodyFieldRowView({ row, isSelected, readOnly, transformation, isTransformationOpen, onSelect,
	onToggleTransformation, onCommitText, isTextQuoted = true, onDelete, onUseFieldLink, onDropFieldLink, children }: Props) {
	const { t } = useI18n('workflow');
	const isEditable = !readOnly && isSelected && (row.value.kind === 'text' || row.value.kind === 'empty');
	const [draft, setDraft] = useState<string | null>(null);
	const commit = () => {
		if (draft !== null && draft !== (typeof row.raw === 'string' ? row.raw : '')) onCommitText(draft);
		setDraft(null);
	};
	const style = { '--body-field-depth': row.depth } as CSSProperties;
	const [isDropTarget, setDropTarget] = useState(false);
	const dropProps = onDropFieldLink ? {
		onDragOver: (event: DragEvent<HTMLElement>) => {
			if (!isFieldLinkDrag(event)) return;
			event.preventDefault();
			event.dataTransfer.dropEffect = 'copy';
			setDropTarget(true);
		},
		onDragLeave: (event: DragEvent<HTMLElement>) => {
			if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setDropTarget(false);
		},
		onDrop: (event: DragEvent<HTMLElement>) => {
			const reference = readFieldLinkDrop(event);
			setDropTarget(false);
			if (!reference) return;
			event.preventDefault();
			onDropFieldLink(reference);
		},
	} : {};

	return <>
		<div className={`bodyFieldRow${isSelected ? ' bodyFieldRow--selected' : ''}${isDropTarget ? ' bodyFieldRow--dropTarget' : ''}`}
			style={style} data-testid={`workflow-body-field-${[...row.namespace, row.name].join('.')}`} onClick={onSelect}
			{...dropProps}>
			<span className='bodyFieldKey' title={row.name}>{row.name}</span>
			<span className='bodyFieldValue'>
				{isEditable
					? <Input value={draft ?? (typeof row.raw === 'string' ? row.raw : '')} testId='workflow-body-field-input'
						onChange={(event) => setDraft(event.target.value)} />
					: <BodyFieldValueView value={row.value} isTextQuoted={isTextQuoted} />}
			</span>
			{isEditable && draft !== null && <Button type='primary' onClick={commit} testId='workflow-body-field-apply'>
				{t('actions.apply')}
			</Button>}
			{transformation && <Tooltip content={t(transformation.hasScript ? 'bodyFields.editTransformation'
				: 'bodyFields.addTransformation')}>
				<span onClick={(event) => event.stopPropagation()}>
					<Button className={`bodyFieldFx${transformation.hasScript ? ' bodyFieldFx--set' : ''}${isTransformationOpen ? ' bodyFieldFx--open' : ''}`}
						testId='workflow-body-field-transformation' onClick={onToggleTransformation}>
						{transformation.hasScript ? 'ƒ JS' : 'ƒ +'}
					</Button>
				</span>
			</Tooltip>}
			{onUseFieldLink && !readOnly && <Tooltip content={t('bodyFields.useFieldLink')}>
				<span className='bodyFieldUseLink' onClick={(event) => {
					event.stopPropagation();
					onUseFieldLink(event.currentTarget);
				}}>
					<IconButton iconProps={{ name: 'link', size: 14 }} type='text' size='xs' ariaLabel={t('bodyFields.useFieldLink')}
						testId='workflow-body-field-use-link' />
				</span>
			</Tooltip>}
			{onDelete && !readOnly && <Tooltip content={t('headerFields.remove')}>
				<span onClick={(event) => event.stopPropagation()}>
					<DeleteIconButton iconSize={14} onClick={onDelete} ariaLabel={t('headerFields.remove')}
						testId={`workflow-request-field-delete-${row.name}`} />
				</span>
			</Tooltip>}
		</div>
		{children}
	</>;
}
