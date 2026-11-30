import { useState, type ReactNode } from 'react';
import { Segmented } from 'antd';
import { Panel } from '@xyflow/react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Button } from '@shared/ui/primitives/Button';
import { Checkbox } from '@shared/ui/primitives/Checkbox';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import { CUSTOM_VIEW_PRESET_ORDER, CUSTOM_VIEW_PRESETS, matchCustomViewPreset } from '../customViewPresets';
import type { CustomViewConfig, SavedCustomView, ViewNodeContent } from '../workflowView.types';
import { SavedCustomViews } from './SavedCustomViews';

const CONTENT_KEYS: ViewNodeContent[] = ['logo', 'verb', 'url', 'links', 'comments'];

type Props = {
	config: CustomViewConfig;
	saved: SavedCustomView[];
	onChange: (config: CustomViewConfig) => void;
	onSave: (name: string) => void;
	onRemoveSaved: (id: string) => void;
};

function Option({ label, children }: { label: string; children: ReactNode }) {
	return <div className='workflowViewOption'>
		<span className='workflowViewOptionLabel'>{label}</span>
		{children}
	</div>;
}

/** The custom view's settings, kept per viewer in the view store. */
export function CustomViewPanel({ config, saved, onChange, onSave, onRemoveSaved }: Props) {
	const { t } = useI18n('workflow');
	const [isOpen, setIsOpen] = useState(true);
	const preset = matchCustomViewPreset(config);
	const segmented = <K extends 'shape' | 'coloring' | 'density' | 'direction' | 'edges'>(
		key: K, values: CustomViewConfig[K][]) =>
		<Segmented<CustomViewConfig[K]> size='small' value={config[key]} data-testid={`workflow-view-custom-${key}`}
			onChange={(value) => onChange({ ...config, [key]: value })}
			options={values.map((value) => ({ value, label: t(`views.custom.${key}.${value}`) }))} />;

	if (!isOpen) {
		return <Panel position='top-right'>
			<Button iconLeft='settings' onClick={() => setIsOpen(true)} testId='workflow-view-custom-open'>
				{t('views.custom.open')}
			</Button>
		</Panel>;
	}

	return <Panel position='top-right' className='workflowViewPanel' data-testid='workflow-view-custom-panel'>
		<div className='workflowViewPanelHead'>
			<span>{t('views.custom.title')}</span>
			<Tooltip content={t('views.custom.close')}>
				<IconButton type='text' size='xs' iconProps={{ name: 'close' }} testId='workflow-view-custom-close'
					onClick={() => setIsOpen(false)} />
			</Tooltip>
		</div>
		<div className='workflowViewPanelBody'>
			<Option label={t('views.custom.presets')}>
				<div className='workflowViewPresets'>
					{CUSTOM_VIEW_PRESET_ORDER.map((key) =>
						<Button key={key} type={preset === key ? 'primary' : 'default'}
							testId={`workflow-view-custom-preset-${key}`}
							onClick={() => onChange(CUSTOM_VIEW_PRESETS[key])}>
							{t(`views.custom.preset.${key}`)}
						</Button>)}
				</div>
			</Option>
			<Option label={t('views.custom.savedViews')}>
				<SavedCustomViews config={config} saved={saved} onApply={onChange} onSave={onSave} onRemove={onRemoveSaved} />
			</Option>
			<Option label={t('views.custom.shape.label')}>{segmented('shape', ['circle', 'pill', 'card'])}</Option>
			<Option label={t('views.custom.content.label')}>
				<div className='workflowViewChecks'>
					{CONTENT_KEYS.map((key) =>
						<Checkbox key={key} checked={config.content[key]} label={t(`views.custom.content.${key}`)}
							testId={`workflow-view-custom-content-${key}`}
							onChange={(checked) => onChange({ ...config, content: { ...config.content, [key]: checked } })} />)}
				</div>
			</Option>
			<Option label={t('views.custom.coloring.label')}>{segmented('coloring', ['system', 'status', 'none'])}</Option>
			<Option label={t('views.custom.layout')}>
				<div className='workflowViewPresets'>
					{segmented('density', ['compact', 'normal'])}
					{segmented('direction', ['horizontal', 'vertical'])}
				</div>
			</Option>
			<Option label={t('views.custom.edges.label')}>{segmented('edges', ['flow', 'flow-and-links', 'links'])}</Option>
		</div>
	</Panel>;
}
