import { useMemo, useState, type KeyboardEvent } from 'react';
import { useSelector } from 'react-redux';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import { Input } from '@shared/ui/primitives/Input';
import { useMethodContext } from '../../../../providers/MethodContext';
import type { RootState } from '../../../../store';
import { MethodColorDot } from '../../../MethodColorDot/MethodColorDot';
import { getReferenceMethods } from '../LegacyBodyReferenceGenerator/legacyBodyReferenceGenerator.utils';
import { getDeclaredBodySample } from '../requestReferenceOptions';
import { startFieldLinkDrag } from './fieldLinkDrag';
import { buildSourceFields, loopIteratorsByArray, matchesSourceFilter } from './sourceFields';

type Props = {
	/** Links the selected body field; null while none that can take a link is selected. */
	onPick: ((reference: string) => void) | null;
};

/**
 * The fields of the earlier steps' sample responses, the steps the reference
 * picker offers: each one dragged onto a body field, or clicked to link the
 * selected one.
 */
export function SourceFieldsPanel({ onPick }: Props) {
	const { t } = useI18n('workflow');
	const { method } = useMethodContext();
	const connection = useSelector((state: RootState) => state.connection.connection);
	const [term, setTerm] = useState('');
	const groups = useMemo(() => {
		if (!connection) return [];
		// The connection's own copy carries the workflow tree index the loop scope is read from.
		const current = connection.fromConnector.method.find((item) => item.id === method.id) ?? method;
		const iterators = loopIteratorsByArray(connection, current);
		return getReferenceMethods(connection, current)
			.map((source) => ({ source, fields: buildSourceFields(getDeclaredBodySample(source, '$'), source.color,
				iterators) }))
			.filter(({ fields }) => fields.length > 0);
	}, [connection, method]);
	const shown = groups.map((group) => ({ ...group, fields: group.fields.filter((field) => matchesSourceFilter(field, term)) }))
		.filter(({ fields }) => fields.length > 0);

	if (!groups.length) return <p className='bodyFocusEmpty'>{t('bodyFields.focus.noSources')}</p>;

	const pickOnKey = (event: KeyboardEvent<HTMLElement>, reference: string) => {
		if ((event.key === 'Enter' || event.key === ' ') && onPick) {
			event.preventDefault();
			onPick(reference);
		}
	};
	return <div className='bodyFocusSources' data-testid='workflow-focus-sources'>
		<Input value={term} placeholder={t('bodyFields.focus.search')} leftSlot={<Icon name='search' size={14} isSubtle />}
			onChange={(event) => setTerm(event.target.value)} testId='workflow-focus-sources-search' />
		{!shown.length && <p className='bodyFocusEmpty'>{t('bodyFields.focus.noMatch')}</p>}
		{shown.map(({ source, fields }) => <div key={source.id} className='bodyFocusSourceGroup'>
			<div className='bodyFocusSourceHead'>
				<MethodColorDot color={source.color} size={12} />
				<span>{source.label || source.name}</span>
			</div>
			{fields.map((field) => <div key={field.path} className={`bodyFocusSourceField${onPick ? ' bodyFocusSourceField--pickable' : ''}`}
				draggable role='button' tabIndex={0} title={t('bodyFields.focus.sourceHint')}
				data-testid={`workflow-focus-source-${field.path}`}
				onDragStart={(event) => startFieldLinkDrag(event, field.reference)}
				onClick={() => onPick?.(field.reference)} onKeyDown={(event) => pickOnKey(event, field.reference)}>
				<Icon name='link' size={11} isSubtle />
				<span className='bodyFocusSourcePath'>{field.label}</span>
				{field.example && <span className='bodyFocusSourceExample'>{field.example}</span>}
			</div>)}
		</div>)}
	</div>;
}
