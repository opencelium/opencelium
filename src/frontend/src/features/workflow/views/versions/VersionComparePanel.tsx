import { Panel } from '@xyflow/react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Button } from '@shared/ui/primitives/Button';
import { Loading } from '@shared/ui/primitives/Loading/Loading';
import { Select } from '@shared/ui/primitives/Select';
import type { WorkflowNodeModel } from '../../types/workflow.types';
import type { VersionDiff } from '../model/versionDiff';
import { ViewDiffBadge } from '../canvas/ViewStepBadges';
import type { NumberedVersion } from './useVersionDiff';

// The newest few are one click away; anything older is in the select.
const QUICK_PICK_COUNT = 3;

type Props = {
	candidates: NumberedVersion[];
	currentNumber: number;
	snapshotId: string | null;
	onSnapshotChange: (snapshotId: string) => void;
	diff: VersionDiff | null;
	isLoading: boolean;
	hasFailed: boolean;
	nodes: WorkflowNodeModel[];
	onSelectNode: (nodeId: string) => void;
};

const whenOf = (version: NumberedVersion, language: string) =>
	new Date(version.createdAt).toLocaleString(language, { dateStyle: 'short', timeStyle: 'short' });

export function VersionComparePanel({ candidates, currentNumber, snapshotId, onSnapshotChange, diff, isLoading,
	hasFailed, nodes, onSelectNode }: Props) {
	const { t, lang } = useI18n('workflow');
	const base = candidates.find((version) => version.snapshotId === snapshotId) ?? null;
	const changes = diff ? [...diff.statusById.entries()] : [];
	const nodeById = new Map([...nodes, ...(diff?.removed ?? [])].map((node) => [node.id, node]));
	const labelOf = (nodeId: string) => {
		const node = nodeById.get(nodeId);
		if (!node) return nodeId;
		if (node.type === 'if') return t('node.if');
		if (node.type === 'loop') return t('node.loop');
		return node.data.subtitle || node.data.title;
	};

	const body = () => {
		if (!candidates.length) return <p className='workflowViewPanelHint'>{t('views.versions.noVersions')}</p>;
		if (isLoading) return <Loading size='sm' />;
		if (hasFailed) return <p className='workflowViewPanelHint'>{t('views.versions.loadFailed')}</p>;
		if (!changes.length) return <p className='workflowViewPanelHint'>{t('views.versions.noChanges')}</p>;
		return <ul className='workflowViewChanges'>
			{changes.map(([nodeId, status]) =>
				<li key={nodeId}>
					<Button type='text' className='workflowViewChange' disabled={status === 'removed'}
						testId={`workflow-view-version-change-${nodeId}`} onClick={() => onSelectNode(nodeId)}>
						<ViewDiffBadge diff={status} />
						<span className='workflowViewChangeLabel'>{labelOf(nodeId)}</span>
					</Button>
				</li>)}
		</ul>;
	};

	return <Panel position='bottom-right' className='workflowViewPanel' data-testid='workflow-view-versions-panel'>
		<div className='workflowViewPanelHead'>
			<span>{base ? t('views.versions.range', { from: base.number, to: currentNumber }) : t('views.versions.title')}</span>
			{!!changes.length && <span className='workflowViewBadge'>{t('views.versions.changeCount', { count: changes.length })}</span>}
		</div>
		<div className='workflowViewPanelBody'>
			{base && <p className='workflowViewPanelHint'>
				{[whenOf(base, lang), base.author, base.comment].filter(Boolean).join(' · ')}
			</p>}
			{!!candidates.length && <div className='workflowViewOption'>
				<span className='workflowViewOptionLabel'>{t('views.versions.compareWith')}</span>
				<div className='workflowViewPresets'>
					{candidates.slice(0, QUICK_PICK_COUNT).map((version) =>
						<Button key={version.snapshotId} type={version.snapshotId === snapshotId ? 'primary' : 'default'}
							testId={`workflow-view-version-quick-${version.number}`}
							onClick={() => onSnapshotChange(version.snapshotId)}>
							{t('views.versions.versionLabel', { number: version.number })}
						</Button>)}
				</div>
				{candidates.length > QUICK_PICK_COUNT && <Select<string> value={snapshotId ?? undefined} sortOptions={false}
					testId='workflow-view-version-select' onChange={onSnapshotChange}
					options={candidates.map((version) => ({ value: version.snapshotId,
						label: `${t('views.versions.versionLabel', { number: version.number })} · ${whenOf(version, lang)}` }))} />}
			</div>}
			{body()}
		</div>
	</Panel>;
}
