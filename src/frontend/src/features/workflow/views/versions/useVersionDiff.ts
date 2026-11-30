import { useEffect, useMemo, useState } from 'react';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import type { HistoryVersionItem } from '../../types/history.types';
import { loadWorkflowConnectionVersion } from '../../api/connectionService';
import { diffWorkflowVersions } from '../model/versionDiff';

type LoadedBase =
	| { status: 'ready'; snapshotId: string; nodes: WorkflowNodeModel[]; edges: WorkflowEdgeModel[] }
	| { status: 'failed'; snapshotId: string };

type Params = {
	connectionId: string | null;
	versions: HistoryVersionItem[];
	nodes: WorkflowNodeModel[];
	isActive: boolean;
};

export type NumberedVersion = HistoryVersionItem & { number: number };

/** Every saved version numbered oldest-first (v1, v2, …), as the history reads them. */
const numberVersions = (versions: HistoryVersionItem[]): NumberedVersion[] =>
	[...versions].sort((left, right) => left.createdAt - right.createdAt)
		.map((version, index) => ({ ...version, number: index + 1 }));

/**
 * The live canvas compared with one saved version. The version is fetched when
 * the view is opened and whenever another one is picked — never in the background.
 */
export const useVersionDiff = ({ connectionId, versions, nodes, isActive }: Params) => {
	const numbered = useMemo(() => numberVersions(versions), [versions]);
	// Older versions only, newest first — the current one is what the canvas already shows.
	const candidates = useMemo(() => numbered.filter((version) => !version.current).reverse(), [numbered]);
	const currentNumber = numbered.find((version) => version.current)?.number ?? numbered.length + 1;
	const [pickedId, setPickedId] = useState<string | null>(null);
	const snapshotId = candidates.some((version) => version.snapshotId === pickedId)
		? pickedId : candidates[0]?.snapshotId ?? null;
	const [base, setBase] = useState<LoadedBase | null>(null);
	// Loading is whatever the last result does not answer yet, so the effect only ever reports results.
	const isLoaded = !!base && base.snapshotId === snapshotId;

	useEffect(() => {
		if (!isActive || !connectionId || !snapshotId) return;
		let isCurrent = true;
		loadWorkflowConnectionVersion(connectionId, snapshotId)
			.then((state) => { if (isCurrent) setBase({ status: 'ready', snapshotId, nodes: state.nodes, edges: state.edges }); })
			.catch(() => { if (isCurrent) setBase({ status: 'failed', snapshotId }); });
		return () => { isCurrent = false; };
	}, [connectionId, isActive, snapshotId]);

	const diff = useMemo(() => base?.status === 'ready' && base.snapshotId === snapshotId
		? diffWorkflowVersions(nodes, base.nodes, base.edges) : null, [base, nodes, snapshotId]);

	return {
		candidates,
		currentNumber,
		snapshotId,
		setSnapshotId: setPickedId,
		diff,
		isLoading: isActive && !!connectionId && !!snapshotId && !isLoaded,
		hasFailed: isLoaded && base?.status === 'failed',
	};
};
