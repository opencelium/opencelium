import { useState } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import ReferenceEnhancement from '../../enhancement/Enhancement/Enhancement';
import { BodyFieldValueView } from '../fields-view/BodyFieldValueView';
import type { BodyFieldList } from '../fields-view/useBodyFieldList';
import { focusTextPrefix, type FocusProperty } from './focusTexts';

type Props = { list: BodyFieldList; messageProperty: FocusProperty; readOnly?: boolean };

/** The selected field's transformation: what it reads, where it writes, and the script between. */
export function FocusTransformation({ list, messageProperty, readOnly }: Props) {
	const { t } = useI18n('workflow');
	const [isPlaygroundOpen, setPlaygroundOpen] = useState(false);
	const row = list.selectedRow;
	const prefix = focusTextPrefix(messageProperty);
	if (!row) return <p className='bodyFocusEmpty'>{t(`${prefix}.selectLinked`)}</p>;
	if (!list.canTransform(row)) return <p className='bodyFocusEmpty'>{t(`${prefix}.notLinked`)}</p>;
	const { editor } = list;
	return <div className='bodyFocusTransformation' data-testid='workflow-focus-transformation'>
		<div className='bodyFocusTarget'>
			<BodyFieldValueView value={row.value} />
			<span className='bodyFocusArrow' aria-hidden>→</span>
			<code>{[...row.namespace, row.name].join('.')}</code>
		</div>
		<ReferenceEnhancement isPlaygroundOpen={isPlaygroundOpen} onPlaygroundOpenChange={setPlaygroundOpen}
			readOnly={readOnly} enhancement={editor.currentEnhancement} directReference={editor.directReference}
			onCreateEnhancement={editor.createEnhancement} onDeleteEnhancement={editor.deleteEnhancement} />
	</div>;
}
