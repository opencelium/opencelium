import { useI18n } from '@shared/i18n/hooks/useI18n';
import { ReferenceChip } from '@shared/ui/reference-chip/ReferenceChip';
import { describeWorkflowReference } from '../../../reference-chip/describeWorkflowReference';
import { useReferenceSourceLabels } from '../../../reference-chip/ReferenceSourceContext';
import type { BodyFieldValue } from './bodyFieldRows';

/** A field's value as the list shows it: chips for references, a summary for containers, the text otherwise. */
export function BodyFieldValueView({ value, isTextQuoted = true }: { value: BodyFieldValue; isTextQuoted?: boolean }) {
	const { t } = useI18n('workflow');
	const labels = useReferenceSourceLabels();
	switch (value.kind) {
		case 'object': return <span className='bodyFieldMuted'>{t('bodyFields.objectCount', { count: value.count })}</span>;
		case 'array': return <span className='bodyFieldMuted'>
			{value.count ? t('bodyFields.arrayCount', { count: value.count }) : t('bodyFields.emptyArray')}
		</span>;
		case 'empty': return <span className='bodyFieldMuted'>{t('bodyFields.empty')}</span>;
		case 'variable': return <span className='bodyFieldVariable' title={t('bodyFields.variableHint')}>{value.name}</span>;
		case 'text': return <span className='bodyFieldText' title={value.text}>{isTextQuoted ? `"${value.text}"` : value.text}</span>;
		case 'literal': return <span className='bodyFieldText'>{value.text}</span>;
		case 'references': return <span className='bodyFieldChips'>
			{value.references.map((reference, index) =>
				<ReferenceChip key={`${reference}-${index}`} {...describeWorkflowReference(reference, labels)} title={reference} />)}
		</span>;
		default: {
			const _exhaustive: never = value;
			return _exhaustive;
		}
	}
}
