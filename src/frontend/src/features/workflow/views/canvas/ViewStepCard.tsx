import type { ReactNode } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import type { ViewStepNodeData } from '../model/viewElements.types';
import { summarizeCondition } from '../model/conditionSummary';
import { ViewStepCondition } from './ViewStepCondition';
import { ViewCommentToggle } from './ViewCommentToggle';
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
			{step.comment && content.comments && <ViewCommentToggle comment={step.comment} />}
		</div>
		{isMethod && content.url && <CardRow label={t('views.card.url')}>
			<code className='workflowViewMono' title={step.url ?? ''}>{step.url || '—'}</code>
		</CardRow>}
		{isMethod && content.links && <CardRow label={t('views.card.links')}>
			<ViewLinkBadges summary={summary} />
		</CardRow>}
		{(step.kind === 'if' || step.kind === 'loop') && <CardRow>
			<ViewStepCondition summary={summarizeCondition(step.node.data.conditionConfig)} />
		</CardRow>}
	</div>;
}
