import { useI18n } from '@shared/i18n/hooks/useI18n';
import type { ViewStepNodeData } from '../model/viewElements.types';
import { ViewStepLogo } from './ViewStepLogo';
import { ViewDiffBadge, ViewLinkBadges, ViewVerbBadge } from './ViewStepBadges';

/** A method as a single line: logo, name and the badges the view asks for. */
export function ViewStepPill({ data }: { data: ViewStepNodeData }) {
	const { step, content } = data;
	return <div className={`workflowViewPill${data.isCompact ? ' workflowViewPill--compact' : ''}`}>
		{content.logo && <span className='workflowViewLogo'><ViewStepLogo node={step.node} size={13} /></span>}
		<b className='workflowViewPillTitle' title={step.label}>{step.label}</b>
		{content.verb && <ViewVerbBadge verb={step.verb} />}
		{content.links && <ViewLinkBadges summary={data.summary} isTotalOnly />}
		<ViewDiffBadge diff={data.diff} />
	</div>;
}

/** The flow's own look — a circle per method, a diamond per operator — for views that only annotate it. */
export function ViewStepCircle({ data }: { data: ViewStepNodeData }) {
	const { t } = useI18n('workflow');
	const { step, content } = data;
	const isOperator = step.kind === 'if' || step.kind === 'loop';
	const label = step.kind === 'if' ? t('node.if') : step.kind === 'loop' ? t('node.loop') : step.label;
	const hasBadges = step.kind === 'method' && (content.verb || content.links);

	return <div className={`workflowViewCircleWrap${data.isCompact ? ' workflowViewCircleWrap--compact' : ''}`}>
		{isOperator
			? <div className='workflowViewDiamond'><span className='operatorInnerText'>{label}</span></div>
			: <div className='workflowViewCircle'><ViewStepLogo node={step.node} size={data.isCompact ? 18 : 22} /></div>}
		<span className='workflowViewCircleDiff'><ViewDiffBadge diff={data.diff} /></span>
		{!isOperator && <div className='workflowViewCircleLabel' title={label}>{label}</div>}
		{hasBadges && <div className='workflowViewCircleBadges'>
			{content.verb && <ViewVerbBadge verb={step.verb} />}
			{content.links && <ViewLinkBadges summary={data.summary} isTotalOnly />}
		</div>}
	</div>;
}
