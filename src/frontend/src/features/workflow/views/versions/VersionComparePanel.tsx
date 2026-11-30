import { Panel } from '@xyflow/react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Button } from '@shared/ui/primitives/Button';
import { Loading } from '@shared/ui/primitives/Loading/Loading';
import { Select } from '@shared/ui/primitives/Select';
import type { HistoryVersionItem } from '../../types/history.types';
import type { WorkflowNodeModel } from '../../types/workflow.types';
import type { VersionDiff } from '../model/versionDiff';
import { ViewDiffBadge } from '../canvas/ViewStepBadges';

type Props = {
	candidates: HistoryVersionItem[];
	snapshotId: string | null;
	onSnapshotChange: (snapshotId: string) => void;
	diff: VersionDiff | null;
	isLoading: boolean;
	hasFailed: boolean;
	/** Current steps plus the ghosts of removed ones, to name every changed step. */
	nodes: WorkflowNodeModel[];
	onSelectNode: (nodeId: string) => void;
};

const versionLabel = (version: HistoryVersionItem, language: string) => {
	const when = new Date(version.createdAt).toLocaleString(language, { dateStyle: 'short', timeStyle: 'short' });
	return [when, version.author, version.comment].filter(Boolean).join(' · ');
};

export function VersionComparePanel({ candidates, snapshotId, onSnapshotChange, diff, isLoading, hasFailed,
	nodes, onSelectNode }: Props) {
	const { t, lang } = useI18n('workflow');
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
			<span>{t('views.versions.title')}</span>
			{!!changes.length && <span className='workflowViewBadge'>{t('views.versions.changeCount', { count: changes.length })}</span>}
		</div>
		<div className='workflowViewPanelBody'>
			{!!candidates.length && <div className='workflowViewOption'>
				<span className='workflowViewOptionLabel'>{t('views.versions.compareWith')}</span>
				<Select<string> value={snapshotId ?? undefined} sortOptions={false} testId='workflow-view-version-select'
					onChange={onSnapshotChange}
					options={candidates.map((version) => ({ value: version.snapshotId,
						label: versionLabel(version, lang) }))} />
			</div>}
			{body()}
		</div>
	</Panel>;
}
