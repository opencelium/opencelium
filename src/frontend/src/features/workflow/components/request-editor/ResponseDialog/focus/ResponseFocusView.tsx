import { useEffect, useState } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { useEditorWindowHostStore } from '../../../../editor-window/editorWindowHostStore';
import type { WorkflowNodeModel } from '../../../../types/workflow.types';
import { ReferenceSourceContext } from '../../../reference-chip/ReferenceSourceContext';
import { FocusColumn } from '../../body-editor/focus-view/FocusColumn';
import '../../body-editor/focus-view/focusView.css';
import { LinkTargetsPanel } from './LinkTargetsPanel';
import { ResponseFieldList } from './ResponseFieldList';
import { ResponseUsageList } from './ResponseUsageList';
import { useResponseFieldRows } from './useResponseFieldRows';
import { useResponseLinking } from './useResponseLinking';
import './responseFocus.css';

/**
 * Focus mode's response, the request views turned around: the sample's fields,
 * the later steps' fields to link one into, and where the selected one is read.
 * The response itself is only read; a link is written into the later step.
 */
export function ResponseFocusView({ node }: { node: WorkflowNodeModel }) {
	const { t } = useI18n('workflow');
	const { rows, hasSample } = useResponseFieldRows(node);
	const linking = useResponseLinking(node);
	const restored = useEditorWindowHostStore((state) => state.restoredResponseField);
	const setRestored = useEditorWindowHostStore((state) => state.setRestoredResponseField);
	const setReturnTo = useEditorWindowHostStore((state) => state.setReturnTo);
	// Back from a step opened under "Used by": the field it was opened from is selected again.
	const [selectedKey, setSelectedKey] = useState<string | null>(() =>
		restored?.nodeId === node.id ? restored.fieldKey : null);
	useEffect(() => {
		if (restored) setRestored(null);
	}, [restored, setRestored]);
	const selected = rows.find((row) => row.key === selectedKey) ?? null;
	const segments = selected?.segments;
	return <ReferenceSourceContext.Provider value={linking.methodLabel}><div className='bodyFocus' data-testid='workflow-response-focus'>
		<div className='bodyFocusGuide'>
			<p>{t(linking.canLink ? 'responseFields.guide' : 'responseFields.guideReadOnly')}</p>
		</div>
		<div className='bodyFocusColumns'>
			<FocusColumn title={t('responseFields.fields')} testId='workflow-focus-column-response'>
				<ResponseFieldList rows={rows} selectedKey={selected?.key ?? null} onSelect={(row) => setSelectedKey(row.key)}
					canDrag={linking.canLink} emptyText={t(hasSample ? 'responseFields.noFields' : 'responseFields.noSample')} />
			</FocusColumn>
			<FocusColumn title={t('responseFields.targets')} testId='workflow-focus-column-targets'>
				{linking.canLink && !segments && <p className='bodyFocusEmpty'>{t('responseFields.selectToLink')}</p>}
				<LinkTargetsPanel targets={linking.targets}
					onLink={linking.canLink && segments ? (target, property, row) => linking.link(segments, target, property, row) : null} />
			</FocusColumn>
			<FocusColumn title={t('responseFields.usedBy')} testId='workflow-focus-column-usages'>
				<ResponseUsageList row={selected}
					onOpen={() => selected && setReturnTo({ nodeId: node.id, fieldKey: selected.key })} />
			</FocusColumn>
		</div>
	</div></ReferenceSourceContext.Provider>;
}
