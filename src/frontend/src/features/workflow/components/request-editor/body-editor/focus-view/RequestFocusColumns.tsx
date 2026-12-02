import type { ReactNode } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { useBodyFieldList, type BodyFieldList } from '../fields-view/useBodyFieldList';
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

function Column({ title, extra, testId, children }: { title: string; extra?: ReactNode; testId: string; children: ReactNode }) {
	return <section className='bodyFocusColumn' data-testid={testId}>
		<div className='bodyFocusColumnTitle'><h5>{title}</h5>{extra}</div>
		<div className='bodyFocusColumnBody'>{children}</div>
	</section>;
}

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
			<Column title={t('bodyFields.focus.sources')} testId='workflow-focus-column-sources'>
				<SourceFieldsPanel onPick={readOnly ? null : list.pickReference} />
			</Column>
			<Column title={title} extra={titleExtra} testId={`workflow-focus-column-${messageProperty}`}>
				{children(list)}
			</Column>
			<Column title={t('bodyFields.focus.transformation')} testId='workflow-focus-column-transformation'>
				<FocusTransformation list={list} messageProperty={messageProperty} readOnly={readOnly} />
			</Column>
		</div>
	</div>;
}
