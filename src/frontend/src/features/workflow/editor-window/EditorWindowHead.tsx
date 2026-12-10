import type { ReactNode } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import type { IconName } from '@shared/ui/primitives/Icon/Icon.types';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tabs } from '@shared/ui/primitives/Tabs';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { WorkflowNodeModel } from '../types/workflow.types';
import { ViewStepLogo } from '../views/canvas/ViewStepLogo';
import { VIEW_EDITOR_TARGETS, type ViewEditorTarget } from '../views/model/viewEditorTargets';

type StyleAction = { icon: IconName; labelKey: string; run: () => void };

type Props = {
	node: WorkflowNodeModel;
	/** What is being edited, shown only where there are no tabs to say it. */
	title: ReactNode;
	tabs: ViewEditorTarget[];
	activeTab: ViewEditorTarget | null;
	tabCounts?: Partial<Record<ViewEditorTarget, number>>;
	styleAction: StyleAction | null;
	/** Back to the response this editor was opened from, while there is one. */
	backAction?: { name: string; run: () => void } | null;
	onSelectTab: ((tab: ViewEditorTarget) => void) | null;
	onClose?: () => void;
};

/** The system a step talks to and how — "i-doit · POST", "Logic block · If". */
const useStepMeta = (node: WorkflowNodeModel) => {
	const { t } = useI18n('workflow');
	switch (node.type) {
		case 'if': return `${t('minimap.legend.operator')} · ${t('views.card.condition')}`;
		case 'loop': return `${t('minimap.legend.operator')} · ${t('views.card.loop')}`;
		case 'system': return [t('minimap.legend.system'), node.data.methodConfig?.method].filter(Boolean).join(' · ');
		default: return [node.data.connector?.title, node.data.methodConfig?.method].filter(Boolean).join(' · ');
	}
};

export function EditorWindowHead({ node, title, tabs, activeTab, tabCounts, styleAction, backAction, onSelectTab,
	onClose }: Props) {
	const { t } = useI18n('workflow');
	const meta = useStepMeta(node);
	const name = node.type === 'if' ? t('node.if') : node.type === 'loop' ? t('node.loop')
		: node.data.subtitle || node.data.title;
	const hasTabs = tabs.length > 1 && !!onSelectTab && !!activeTab;

	return <>
		<header className='editorWindowHead'>
			{backAction && <Tooltip content={t('editorWindow.backTo', { name: backAction.name })}>
				<IconButton type='text' size='sm' iconProps={{ name: 'arrow-left', size: 14 }}
					ariaLabel={t('editorWindow.backTo', { name: backAction.name })}
					testId='workflow-editor-window-back' onClick={backAction.run} />
			</Tooltip>}
			<span className='workflowViewLogo editorWindowLogo'><ViewStepLogo node={node} size={16} /></span>
			<span className='editorWindowTitle'>
				<b title={name}>{name}</b>
				<small>{hasTabs ? meta : [meta, title].filter(Boolean).map((part, index) =>
					<span key={index}>{index > 0 && ' · '}{part}</span>)}</small>
			</span>
			{styleAction && <Tooltip content={t(styleAction.labelKey)}>
				<IconButton type='text' size='sm' iconProps={{ name: styleAction.icon, size: 14 }} ariaLabel={t(styleAction.labelKey)}
					testId='workflow-editor-window-style' onClick={styleAction.run} />
			</Tooltip>}
			{onClose && <Tooltip content={t('actions.close')}>
				<IconButton type='text' size='sm' iconProps={{ name: 'close', size: 14 }} ariaLabel={t('actions.close')}
					testId='workflow-editor-window-close' onClick={onClose} />
			</Tooltip>}
		</header>
		{hasTabs && <div className='editorWindowTabs' data-testid='workflow-editor-window-tabs'>
			<Tabs value={activeTab} onChange={(key) => onSelectTab(key as ViewEditorTarget)}
				items={tabs.map((tab) => ({
					key: tab,
					content: null,
					label: <span className='editorWindowTab' data-testid={`workflow-editor-window-tab-${tab}`}>
						<Icon name={VIEW_EDITOR_TARGETS[tab].icon} size={14} color='inherit' />
						{t(VIEW_EDITOR_TARGETS[tab].labelKey)}
						{!!tabCounts?.[tab] && <span className='editorWindowTabCount'>{tabCounts[tab]}</span>}
					</span>,
				}))} />
		</div>}
	</>;
}
