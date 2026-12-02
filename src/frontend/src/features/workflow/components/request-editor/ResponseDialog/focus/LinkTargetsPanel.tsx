import { useState } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import { Input } from '@shared/ui/primitives/Input';
import { MethodColorDot } from '../../../MethodColorDot/MethodColorDot';
import type { BodyFieldRow } from '../../body-editor/fields-view/bodyFieldRows';
import { LinkTargetRow } from './LinkTargetRow';
import { canTakeLink, type LinkProperty, type LinkTargetStep } from './linkTargets';

type Props = {
	targets: LinkTargetStep[];
	/** Links the selected response field into a row; null while none that can be linked is selected. */
	onLink: ((target: LinkTargetStep, property: LinkProperty, row: BodyFieldRow) => void) | null;
};

const matches = (target: LinkTargetStep, row: BodyFieldRow, term: string) => !term
	|| [target.method.label, target.method.name, ...row.namespace, row.name]
		.some((text) => text?.toLowerCase().includes(term.toLowerCase()));

/** The body and header fields of the steps that can read this response, each a place to link the selected field into. */
export function LinkTargetsPanel({ targets, onLink }: Props) {
	const { t } = useI18n('workflow');
	const [term, setTerm] = useState('');
	if (!targets.length) return <p className='bodyFocusEmpty'>{t('responseFields.noTargets')}</p>;
	const shown = targets.map((target) => ({ target, fields: target.fields
		.map(({ property, rows }) => ({ property, rows: rows.filter((row) => matches(target, row, term)) }))
		.filter(({ rows }) => rows.length > 0) }))
		.filter(({ fields }) => fields.length > 0);

	return <div className='bodyFocusSources' data-testid='workflow-response-link-targets'>
		<Input value={term} placeholder={t('responseFields.searchTargets')} leftSlot={<Icon name='search' size={14} isSubtle />}
			onChange={(event) => setTerm(event.target.value)} testId='workflow-response-link-targets-search' />
		{!shown.length && <p className='bodyFocusEmpty'>{t('bodyFields.focus.noMatch')}</p>}
		{shown.map(({ target, fields }) => <div key={target.method.id} className='bodyFocusSourceGroup'>
			<div className='bodyFocusSourceHead'>
				<MethodColorDot color={target.method.color} size={12} />
				<span>{target.method.label || target.method.name}</span>
			</div>
			{fields.map(({ property, rows }) => <div key={property} className='responseLinkProperty'>
				<span className='responseLinkPropertyName'>{t(`responseFields.target.${property}`)}</span>
				{rows.map((row) => <LinkTargetRow key={row.key} row={row} property={property}
					testId={`workflow-response-link-target-${target.method.id}-${property}-${[...row.namespace, row.name].join('.')}`}
					onLink={onLink && canTakeLink(row) ? () => onLink(target, property, row) : null} />)}
			</div>)}
		</div>)}
	</div>;
}
