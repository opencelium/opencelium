import { useState } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { DeleteIconButton } from '@shared/ui/actions/DeleteIconButton';
import { Button } from '@shared/ui/primitives/Button';
import { Input } from '@shared/ui/primitives/Input';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { CustomViewConfig, SavedCustomView } from '../workflowView.types';
import { sameCustomViewConfig } from '../customViewPresets';

type Props = {
	config: CustomViewConfig;
	saved: SavedCustomView[];
	onApply: (config: CustomViewConfig) => void;
	onSave: (name: string) => void;
	onRemove: (id: string) => void;
};

/** The viewer's own named views, kept beside the built-in presets. */
export function SavedCustomViews({ config, saved, onApply, onSave, onRemove }: Props) {
	const { t } = useI18n('workflow');
	const [draftName, setDraftName] = useState<string | null>(null);
	const save = () => {
		const name = draftName?.trim();
		if (!name) return;
		onSave(name);
		setDraftName(null);
	};

	return <div className='workflowViewSaved'>
		{saved.map((view) =>
			<span key={view.id} className='workflowViewSavedItem'>
				<Button type={sameCustomViewConfig(view.config, config) ? 'primary' : 'default'}
					testId={`workflow-view-custom-saved-${view.id}`} onClick={() => onApply(view.config)}>
					{view.name}
				</Button>
				<Tooltip content={t('views.custom.removeSaved', { name: view.name })}>
					<DeleteIconButton testId={`workflow-view-custom-saved-remove-${view.id}`}
						ariaLabel={t('views.custom.removeSaved', { name: view.name })} onClick={() => onRemove(view.id)} />
				</Tooltip>
			</span>)}
		{draftName === null
			? <Button type='dashed' iconLeft='plus' testId='workflow-view-custom-save'
				onClick={() => setDraftName('')}>{t('views.custom.saveAs')}</Button>
			: <span className='workflowViewSavedDraft'>
				<Input value={draftName} placeholder={t('views.custom.namePlaceholder')} testId='workflow-view-custom-save-name'
					onChange={(event) => setDraftName(event.target.value)} />
				<Button type='primary' disabled={!draftName.trim()} testId='workflow-view-custom-save-confirm'
					onClick={save}>{t('actions.save')}</Button>
			</span>}
	</div>;
}
