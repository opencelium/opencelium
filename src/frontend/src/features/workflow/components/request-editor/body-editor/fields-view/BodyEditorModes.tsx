import { useMemo, useState } from 'react';
import { Segmented } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import { useMethodContext } from '../../../../providers/MethodContext';
import { selectWindowStyle, useWorkflowViewStore } from '../../../../views/workflowViewStore';
import { BodyEditor } from '../BodyEditor/BodyEditor';
import { buildBodyFieldRows, countBodyFieldLinks } from './bodyFieldRows';
import { BodyFieldsView } from './BodyFieldsView';

type BodyMode = 'fields' | 'json';

/**
 * In a docked window a JSON body opens as its field list: the popover and the
 * inspector show the list alone, the drawer and focus mode keep the JSON editor
 * one switch away.
 * The modal dialog keeps the JSON editor it always had; XML and GraphQL bodies
 * have only their own editor.
 */
export function BodyEditorModes() {
	const windowStyle = useWorkflowViewStore(selectWindowStyle);
	const { method } = useMethodContext();
	const isJson = method.request.body?.data !== 'graphql' && method.request.body?.format !== 'xml';
	if (windowStyle === 'modal' || !isJson) return <BodyEditor />;
	// The popover and the inspector show the field list alone; the JSON stays one double-click away, in the
	// dialog. The drawer and focus mode, made for longer work, keep the JSON view beside it.
	return <BodyFieldsWithJson hasJsonView={windowStyle === 'drawer' || windowStyle === 'focus'} />;
}

function BodyFieldsWithJson({ hasJsonView }: { hasJsonView: boolean }) {
	const { t } = useI18n('workflow');
	const { method } = useMethodContext();
	const [mode, setMode] = useState<BodyMode>('fields');
	const fields = method.request.body?.fields;
	const source = useMemo(() => (fields || {}) as Record<string, unknown>, [fields]);
	const linkCount = useMemo(() => countBodyFieldLinks(buildBodyFieldRows(source)), [source]);

	return <div className='bodyEditorModes'>
		{(hasJsonView || linkCount > 0) && <div className='bodyEditorModesBar'>
			{hasJsonView && <Segmented<BodyMode> size='small' value={mode} onChange={setMode} data-testid='workflow-body-mode'
				options={[{ value: 'fields', label: t('bodyFields.modeFields') }, { value: 'json', label: 'JSON' }]} />}
			{linkCount > 0 && <span className='workflowViewBadge workflowViewBadge--link'>
				<Icon name='link' size={10} color='inherit' />{t('bodyFields.linkCount', { count: linkCount })}
			</span>}
		</div>}
		<div className='bodyEditorModesMain'>
			{mode === 'fields' || !hasJsonView
				? <BodyFieldsView source={source}
					emptyText={t(hasJsonView ? 'bodyFields.noFields' : 'bodyFields.noFieldsOpenEditor')} />
				: <BodyEditor />}
		</div>
	</div>;
}
