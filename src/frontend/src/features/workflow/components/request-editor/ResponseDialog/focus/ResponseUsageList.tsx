import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Button } from '@shared/ui/primitives/Button';
import { useEditorWindowContext } from '../../../../editor-window/EditorWindowContext';
import { MethodColorDot } from '../../../MethodColorDot/MethodColorDot';
import type { ResponseFieldRow } from './responseFieldRows';
import type { ResponseUsage } from './responseUsages';

const targetText = (usage: ResponseUsage, t: (key: string) => string) =>
	usage.targetPath ? `${t(`responseFields.target.${usage.target}`)} · ${usage.targetPath}`
		: t(`responseFields.target.${usage.target}`);

/** Where the selected response field is read, each place one click from its editor. */
type Props = {
	row: ResponseFieldRow | null;
	/** Before a usage's editor opens, so that editor can lead back here. */
	onOpen: () => void;
};

export function ResponseUsageList({ row, onOpen }: Props) {
	const { t } = useI18n('workflow');
	const context = useEditorWindowContext();
	if (!row) return <p className='bodyFocusEmpty'>{t('responseFields.selectField')}</p>;
	if (!row.usages.length) return <p className='bodyFocusEmpty'>{t('responseFields.noUsages')}</p>;
	return <ul className='responseUsageList' data-testid='workflow-response-usages'>
		{row.usages.map((usage, index) => <li key={`${usage.consumerNodeId}:${usage.target}:${usage.targetPath}:${index}`}
			className='responseUsage'>
			<MethodColorDot color={usage.consumerColor} size={10} />
			<span className='responseUsageText'>
				<span className='responseUsageStep'>{usage.consumerLabel}</span>
				<span className='responseUsageTarget'>{targetText(usage, t)}</span>
			</span>
			<span className='responseUsagePath'>{usage.field || '$'}</span>
			{usage.isScript && <span className='workflowViewBadge'>ƒ</span>}
			{context && <Button type='link' testId={`workflow-response-usage-open-${index}`}
				onClick={() => {
					onOpen();
					context.openEditor(usage.consumerNodeId, usage.target);
				}}>
				{t('responseFields.open')}
			</Button>}
		</li>)}
	</ul>;
}
