import { useMemo, useState } from 'react';
import { useSelector } from 'react-redux';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Button } from '@shared/ui/primitives/Button';
import { Typography } from '@shared/ui/primitives/Typography';
import { useMethodContext } from '../../../../providers/MethodContext';
import type { RootState } from '../../../../store';
import { selectWindowStyle, useWorkflowViewStore } from '../../../../views/workflowViewStore';
import { useRequestObjectCommit } from '../../shared/useRequestObjectCommit';
import { RequestFocusColumns } from '../focus-view/RequestFocusColumns';
import { BodyFieldListView, BodyFieldsView } from './BodyFieldsView';
import { HeaderAddRow } from './HeaderAddRow';

/**
 * A method's headers in a docked window: one row per header, removed from its
 * row, added under the title. Values are edited in place as in the body list;
 * field links are added in the dialog's JSON view, or dragged in from the
 * earlier steps' fields in focus mode.
 */
export function HeaderFieldsView({ readOnly }: { readOnly?: boolean }) {
	const { t } = useI18n('workflow');
	const { method } = useMethodContext();
	const connection = useSelector((state: RootState) => state.connection.connection);
	const { commit } = useRequestObjectCommit({ connection, method, messageProperty: 'header' });
	const header = method.request.header;
	const source = useMemo(() => (header || {}) as Record<string, unknown>, [header]);
	const [isAdding, setAdding] = useState(false);
	const isFocus = useWorkflowViewStore((state) => selectWindowStyle(state) === 'focus');

	const change = (updated: Record<string, unknown>, name: string, nextValue: unknown) => commit({
		updated_src: updated, existing_src: source, namespace: [], name,
		existing_value: (source[name] ?? null) as never, new_value: nextValue as never,
	});
	const remove = (name: string) => {
		const updated = { ...source };
		delete updated[name];
		change(updated, name, undefined);
	};
	const add = (name: string, value: string) => {
		if (change({ ...source, [name]: value }, name, value)) setAdding(false);
	};

	const addButton = !readOnly && !isAdding && <Button type='link' onClick={() => setAdding(true)} testId='workflow-header-add'>
		{t('headerFields.addLink')}
	</Button>;
	const addRow = isAdding && <HeaderAddRow existingNames={new Set(Object.keys(source))} onAdd={add}
		onCancel={() => setAdding(false)} />;

	if (isFocus) return <RequestFocusColumns messageProperty='header' source={source} readOnly={readOnly}
		title={t('headerFields.title')} titleExtra={addButton}>
		{(list) => <>
			{addRow}
			<BodyFieldListView list={list} messageProperty='header' readOnly={readOnly}
				emptyText={t('headerFields.none')} onDeleteField={remove} />
		</>}
	</RequestFocusColumns>;

	return <div className='requestFieldsSection' data-testid='workflow-header-list'>
		<div className='requestFieldsSectionHead'>
			<Typography variant='section-label'>{t('headerFields.title')}</Typography>
			{addButton}
		</div>
		{addRow}
		<BodyFieldsView source={source} messageProperty='header' readOnly={readOnly}
			emptyText={t('headerFields.none')} onDeleteField={remove} />
		<p className='requestFieldsHint'>{t('headerFields.hint')}</p>
	</div>;
}
