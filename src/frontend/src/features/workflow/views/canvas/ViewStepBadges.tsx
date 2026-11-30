import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import type { NodeBindingSummary } from '../../lens/bindingLens.types';
import type { VersionDiffStatus } from '../workflowView.types';

export function ViewVerbBadge({ verb }: { verb: string | null }) {
	return verb ? <span className='workflowViewVerb'>{verb}</span> : null;
}

/** Field links the step reads (in) and offers to later steps (out). */
export function ViewLinkBadges({ summary, isTotalOnly = false }: {
	summary: NodeBindingSummary | null; isTotalOnly?: boolean;
}) {
	const { t } = useI18n('workflow');
	const receives = summary?.receives ?? 0;
	const provides = summary?.provides ?? 0;
	if (isTotalOnly) {
		if (!receives && !provides) return null;
		return <span className='workflowViewBadge workflowViewBadge--link'>
			<Icon name='link' size={10} color='inherit' />{receives + provides}
		</span>;
	}
	return <>
		<span className='workflowViewBadge workflowViewBadge--link'>
			<Icon name='link' size={10} color='inherit' />{t('views.card.linksIn', { count: receives })}
		</span>
		<span className='workflowViewBadge'>{t('views.card.linksOut', { count: provides })}</span>
		{!!summary?.broken && <span className='workflowViewBadge workflowViewBadge--error'>
			{t('bindingLens.brokenCount', { count: summary.broken })}
		</span>}
	</>;
}

export function ViewDiffBadge({ diff }: { diff: VersionDiffStatus | null }) {
	const { t } = useI18n('workflow');
	if (!diff) return null;
	return <span className={`workflowViewBadge workflowViewDiffBadge workflowViewDiffBadge--${diff}`}>
		{t(`views.diff.${diff}`)}
	</span>;
}
