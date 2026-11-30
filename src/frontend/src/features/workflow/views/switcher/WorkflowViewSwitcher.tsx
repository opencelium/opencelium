import { Segmented } from 'antd';
import { useBreakpoints } from '@app/hooks/useBreakpoints';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import type { IconName } from '@shared/ui/primitives/Icon/Icon.types';
import { Select } from '@shared/ui/primitives/Select';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { WorkflowViewMode } from '../workflowView.types';
import { useWorkflowViewStore } from '../workflowViewStore';

const VIEWS: { mode: WorkflowViewMode; icon: IconName }[] = [
	{ mode: 'flow', icon: 'workflow' },
	{ mode: 'detail', icon: 'layout-grid' },
	{ mode: 'data', icon: 'bindings' },
	{ mode: 'list', icon: 'list' },
	{ mode: 'swimlanes', icon: 'rows' },
	{ mode: 'versions', icon: 'history' },
	{ mode: 'custom', icon: 'sliders' },
];

// Below this the labels go and only the icons stay; below the second, a select replaces the strip.
const ICONS_ONLY_BELOW_WIDTH = 1800;
const SELECT_BELOW_WIDTH = 900;

type Props = {
	/** The data-flow view is the binding lens; its open state belongs to the page. */
	isLensOpen: boolean;
	onToggleLens: () => void;
};

export function WorkflowViewSwitcher({ isLensOpen, onToggleLens }: Props) {
	const { t } = useI18n('workflow');
	const { width } = useBreakpoints();
	const storedMode = useWorkflowViewStore((state) => state.mode);
	const setMode = useWorkflowViewStore((state) => state.setMode);
	const value: WorkflowViewMode = isLensOpen ? 'data' : storedMode;

	const select = (next: WorkflowViewMode) => {
		if (next === value) return;
		if (next === 'data') {
			setMode('flow');
			if (!isLensOpen) onToggleLens();
			return;
		}
		if (isLensOpen) onToggleLens();
		setMode(next);
	};

	if (width < SELECT_BELOW_WIDTH) {
		return <div className='workflowViewSwitcherSelect'>
			<Select<WorkflowViewMode> value={value} sortOptions={false} onChange={select}
				testId='workflow-view-switcher'
				options={VIEWS.map((view) => ({ value: view.mode, label: t(`views.modes.${view.mode}`) }))} />
		</div>;
	}

	const isIconsOnly = width < ICONS_ONLY_BELOW_WIDTH;
	return <Segmented<WorkflowViewMode> className='workflowViewSwitcher' size='small' value={value}
		onChange={select} aria-label={t('views.switcherLabel')} data-testid='workflow-view-switcher'
		options={VIEWS.map((view) => ({
			value: view.mode,
			label: <Tooltip content={isIconsOnly
				? `${t(`views.modes.${view.mode}`)} — ${t(`views.descriptions.${view.mode}`)}`
				: t(`views.descriptions.${view.mode}`)}>
				<span className='workflowViewSwitcherOption' data-testid={`workflow-view-switcher-${view.mode}`}>
					<Icon name={view.icon} size={14} color='inherit' />
					{!isIconsOnly && <span>{t(`views.modes.${view.mode}`)}</span>}
				</span>
			</Tooltip>,
		}))} />;
}
