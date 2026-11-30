import type { ReactNode } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import type { ViewStepNodeData } from '../model/viewElements.types';
import { ViewStepLogo } from './ViewStepLogo';
import { ViewDiffBadge, ViewLinkBadges, ViewVerbBadge } from './ViewStepBadges';

function CardRow({ label, children }: { label?: string; children: ReactNode }) {
	return <div className='workflowViewCardRow'>
		{label && <span className='workflowViewCardRowLabel'>{label}</span>}
		{children}
	</div>;
}

/** A step as a card: what it calls and what it exchanges, readable without opening it. */
export function ViewStepCard({ data }: { data: ViewStepNodeData }) {
	const { t } = useI18n('workflow');
	const { step, content, summary } = data;
	const isMethod = step.kind === 'method';
	const title = step.kind === 'if' ? t('node.if') : step.kind === 'loop' ? t('node.loop') : step.label;

	return <div className={`workflowViewCard${data.isCompact ? ' workflowViewCard--compact' : ''}`}>
		<div className='workflowViewCardHead'>
			{content.logo && <span className='workflowViewLogo'><ViewStepLogo node={step.node} size={14} /></span>}
			<b className='workflowViewCardTitle' title={title}>{title}</b>
			{isMethod && content.verb && <ViewVerbBadge verb={step.verb} />}
			{!isMethod && <span className='workflowViewBadge'>
				{t(step.kind === 'loop' ? 'views.card.loop' : 'views.card.condition')}
			</span>}
			<ViewDiffBadge diff={data.diff} />
		</div>
		{isMethod && content.url && <CardRow label={t('views.card.url')}>
			<code className='workflowViewMono' title={step.url ?? ''}>{step.url || '—'}</code>
		</CardRow>}
		{isMethod && content.links && <CardRow label={t('views.card.links')}>
			<ViewLinkBadges summary={summary} />
		</CardRow>}
		{step.kind === 'if' && <CardRow>
			<span className='workflowViewCondition' title={step.condition ?? ''}>
				{step.condition || t('views.card.noCondition')}
			</span>
		</CardRow>}
		{step.kind === 'loop' && <CardRow label={t('views.card.over')}>
			<code className='workflowViewMono' title={step.condition ?? ''}>
				{step.condition || t('views.card.noCondition')}
			</code>
		</CardRow>}
		{content.comments && step.comment && <CardRow>
			<span className='workflowViewComment' title={step.comment}>
				<Icon name='comment' size={12} color='primary' />{step.comment}
			</span>
		</CardRow>}
	</div>;
}
