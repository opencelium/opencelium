import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Checkbox } from '@shared/ui/primitives/Checkbox';
import { Icon } from '@shared/ui/primitives/Icon';
import { Input } from '@shared/ui/primitives/Input';
import type { StepListFilter } from './stepListFilter';

type Props = {
	filter: StepListFilter;
	shownCount: number;
	totalCount: number;
	onChange: (filter: StepListFilter) => void;
};

export function StepListToolbar({ filter, shownCount, totalCount, onChange }: Props) {
	const { t } = useI18n('workflow');
	return <div className='workflowViewListToolbar'>
		<div className='workflowViewListSearch'>
			<Input value={filter.query} placeholder={t('views.list.search')} testId='workflow-view-list-search'
				leftSlot={<Icon name='search' size={14} isSubtle />}
				onChange={(event) => onChange({ ...filter, query: event.target.value })} />
		</div>
		<Checkbox checked={filter.isLinkedOnly} label={t('views.list.linkedOnly')} testId='workflow-view-list-linked-only'
			onChange={(isLinkedOnly) => onChange({ ...filter, isLinkedOnly })} />
		<span className='workflowViewListCount'>
			{shownCount === totalCount ? t('views.list.count', { count: totalCount })
				: t('views.list.filteredCount', { shown: shownCount, total: totalCount })}
		</span>
		<span className='workflowViewListHint'>{t('views.list.keyboardHint')}</span>
	</div>;
}
