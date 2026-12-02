import { useState, type DragEvent } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { BodyFieldValueView } from '../../body-editor/fields-view/BodyFieldValueView';
import type { BodyFieldRow } from '../../body-editor/fields-view/bodyFieldRows';
import { isResponseFieldDrag } from './responseFieldDrag';
import type { LinkProperty } from './linkTargets';

type Props = {
	row: BodyFieldRow;
	property: LinkProperty;
	testId: string;
	/** Links the selected response field here; null where no link can go, or none is selected. */
	onLink: (() => void) | null;
};

/** One request field of a later step: clicked, or dropped on, to link the selected response field into it. */
export function LinkTargetRow({ row, property, testId, onLink }: Props) {
	const { t } = useI18n('workflow');
	const [isOver, setOver] = useState(false);
	const accepts = (event: DragEvent) => !!onLink && isResponseFieldDrag(event);
	const className = ['responseLinkTarget', onLink ? 'responseLinkTarget--linkable' : '',
		isOver ? 'bodyFieldRow--dropTarget' : ''].filter(Boolean).join(' ');
	return <div className={className} style={{ paddingLeft: 10 + row.depth * 16 }} data-testid={testId}
		role={onLink ? 'button' : undefined} tabIndex={onLink ? 0 : undefined}
		title={onLink ? t('responseFields.linkHere') : undefined}
		onClick={() => onLink?.()}
		onKeyDown={(event) => {
			if (!onLink || (event.key !== 'Enter' && event.key !== ' ')) return;
			event.preventDefault();
			onLink();
		}}
		onDragOver={(event) => {
			if (!accepts(event)) return;
			event.preventDefault();
			setOver(true);
		}}
		onDragLeave={() => setOver(false)}
		onDrop={(event) => {
			setOver(false);
			if (!accepts(event)) return;
			event.preventDefault();
			onLink?.();
		}}>
		<span className='responseLinkTargetName'>{row.name}</span>
		<span className='responseLinkTargetValue'>
			<BodyFieldValueView value={row.value} isTextQuoted={property === 'body'} />
		</span>
	</div>;
}
