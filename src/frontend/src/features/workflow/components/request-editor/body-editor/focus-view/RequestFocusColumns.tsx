import type { ReactNode } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { useBodyFieldList, type BodyFieldList } from '../fields-view/useBodyFieldList';
import { FocusColumn } from './FocusColumn';
import { FocusLinkGuide } from './FocusLinkGuide';
import { FocusTransformation } from './FocusTransformation';
import { SourceFieldsPanel } from './SourceFieldsPanel';
import type { FocusProperty } from './focusTexts';
import './focusView.css';

type Props = {
	messageProperty: FocusProperty;
	source: Record<string, unknown>;
	isLinkedOnly?: boolean;
	/** The middle column's title. */
	title: string;
	/** Beside the middle column's title, e.g. "+ Header". */
	titleExtra?: ReactNode;
	readOnly?: boolean;
	/** The middle column: the request's fields, rendered from the list state shared with the other columns. */
	children: (list: BodyFieldList) => ReactNode;
};

/**
 * Focus mode's body or header, for large requests: the earlier steps' fields on
 * the left to drag in, the request's fields in the middle, the selected field's
 * transformation on the right — linking and transforming without a picker.
 */
export function RequestFocusColumns({ messageProperty, source, isLinkedOnly, title, titleExtra, readOnly, children }: Props) {
	const { t } = useI18n('workflow');
	const list = useBodyFieldList({ source, messageProperty, isLinkedOnly, isTransformationAside: true, canLinkFields: true });
	return <div className='bodyFocus'>
		<FocusLinkGuide messageProperty={messageProperty} />
		<div className='bodyFocusColumns' data-testid={`workflow-focus-columns-${messageProperty}`}>
			<FocusColumn title={t('bodyFields.focus.sources')} testId='workflow-focus-column-sources'>
				<SourceFieldsPanel onPick={readOnly ? null : list.pickReference} />
			</FocusColumn>
			<FocusColumn title={title} extra={titleExtra} testId={`workflow-focus-column-${messageProperty}`}>
				{children(list)}
			</FocusColumn>
			<FocusColumn title={t('bodyFields.focus.transformation')} testId='workflow-focus-column-transformation'>
				<FocusTransformation list={list} messageProperty={messageProperty} readOnly={readOnly} />
			</FocusColumn>
		</div>
	</div>;
}
