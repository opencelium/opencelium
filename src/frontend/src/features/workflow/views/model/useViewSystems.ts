import { useMemo } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { useTheme } from '@shared/theme/hooks/useTheme';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import { buildMinimapModel, type MinimapGroup } from '../../components/WorkflowCanvas/minimap/minimap.model';
import { groupColor } from '../../components/WorkflowCanvas/minimap/minimapPalette';

export type ViewSystem = { key: string; label: string; color: string };

const START_KEY = 'start';

/**
 * Which system each step talks to, coloured exactly like the minimap legend so a
 * connector reads as the same colour in every view of the same workflow.
 */
export const useViewSystems = (nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[]) => {
	const { t } = useI18n('workflow');
	const { themeMode } = useTheme();

	return useMemo(() => {
		const model = buildMinimapModel(nodes, edges);
		const labelOf = (group: MinimapGroup) => {
			switch (group.kind) {
				case 'connector': return group.label;
				case 'system': return t('minimap.legend.system');
				case 'notification': return t('minimap.legend.notification');
				case 'trigger': return t('minimap.legend.trigger');
				case 'operator': return t('minimap.legend.operator');
				default: {
					const _exhaustive: never = group;
					return _exhaustive;
				}
			}
		};
		const systems = new Map<string, ViewSystem>(model.groups.map((group) => [group.key,
			{ key: group.key, label: labelOf(group), color: groupColor(group, themeMode) }]));
		const start: ViewSystem = { key: START_KEY, label: t('views.startLane'),
			color: 'var(--color-border-strong)' };
		const keyByNodeId = new Map(model.dots.map((dot) => [dot.id, dot.groupKey]));
		const systemOf = (nodeId: string): ViewSystem => {
			const key = keyByNodeId.get(nodeId);
			return (key && systems.get(key)) || start;
		};
		return { systemOf, systems: [start, ...systems.values()] };
	}, [edges, nodes, t, themeMode]);
};
