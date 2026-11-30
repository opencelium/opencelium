import type { ColumnDef } from '@tanstack/react-table';
import { IconButton } from '@shared/ui/primitives/IconButton';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { NodeBindingSummary } from '../../lens/bindingLens.types';
import type { ViewSystem } from '../model/useViewSystems';
import type { ViewStep } from '../model/viewSteps';
import { editorTargetsOf, VIEW_EDITOR_TARGETS, type ViewEditorTarget } from '../model/viewEditorTargets';
import { ViewStepLogo } from '../canvas/ViewStepLogo';
import { ViewLinkBadges, ViewVerbBadge } from '../canvas/ViewStepBadges';

type TFunction = (key: string, values?: Record<string, unknown>) => string;

export type StepListRow = { step: ViewStep; system: ViewSystem; summary: NodeBindingSummary | null };

type Params = {
	t: TFunction;
	isEditLocked: boolean;
	onOpenEditor: (nodeId: string, target: ViewEditorTarget) => void;
};

export const stepNameOf = (step: ViewStep, t: TFunction) => {
	if (step.kind === 'if') return `${t('node.if')}${step.condition ? ` · ${step.condition}` : ''}`;
	if (step.kind === 'loop') return `${t('node.loop')}${step.condition ? ` · ${step.condition}` : ''}`;
	return step.label;
};

export const getStepListColumns = ({ t, isEditLocked, onOpenEditor }: Params): ColumnDef<StepListRow>[] => [
	{
		id: 'index',
		accessorFn: (row) => row.step.order,
		header: () => t('views.list.columns.index'),
		cell: ({ row }) => <span className='workflowViewListIndex'>{row.original.step.order + 1}</span>,
		meta: { width: '48px' },
	},
	{
		id: 'step',
		accessorFn: (row) => stepNameOf(row.step, t).toLowerCase(),
		header: () => t('views.list.columns.step'),
		cell: ({ row }) => {
			const { step } = row.original;
			const name = stepNameOf(step, t);
			return <span className='workflowViewListStep' data-step-id={step.id}
				style={{ paddingLeft: step.depth * 20 }}>
				{step.depth > 0 && <span className='workflowViewListIndent' aria-hidden />}
				{step.branch === 'true' && <span className='workflowViewListBranch'>{t('node.branchTrue')}</span>}
				{step.branch === 'continue' && <span className='workflowViewListBranch'>{t('node.branchContinue')}</span>}
				<span className='workflowViewLogo'><ViewStepLogo node={step.node} size={13} /></span>
				<b className='workflowViewListName' title={name}>{name}</b>
			</span>;
		},
	},
	{
		id: 'system',
		accessorFn: (row) => row.system.label.toLowerCase(),
		header: () => t('views.list.columns.system'),
		cell: ({ row }) => row.original.step.kind === 'start' ? null
			: <span className='workflowViewListSystem'>
				<i className='workflowViewSwatch' style={{ background: row.original.system.color }} />
				{row.original.system.label}
			</span>,
	},
	{
		id: 'request',
		accessorFn: (row) => row.step.url ?? '',
		header: () => t('views.list.columns.request'),
		cell: ({ row }) => row.original.step.kind !== 'method' ? null
			: <span className='workflowViewListRequest'>
				<ViewVerbBadge verb={row.original.step.verb} />
				<code className='workflowViewMono' title={row.original.step.url ?? ''}>{row.original.step.url}</code>
			</span>,
	},
	{
		id: 'links',
		accessorFn: (row) => (row.summary?.receives ?? 0) + (row.summary?.provides ?? 0),
		header: () => t('views.list.columns.links'),
		cell: ({ row }) => row.original.step.kind !== 'method' ? null
			: <span className='workflowViewListBadges'><ViewLinkBadges summary={row.original.summary} /></span>,
	},
	{
		id: 'open',
		enableSorting: false,
		header: () => t('views.list.columns.open'),
		meta: { align: 'right', fillTrailingSpace: true },
		cell: ({ row }) => <span className='workflowViewListActions'>
			{editorTargetsOf(row.original.step.node).map((target) =>
				<Tooltip key={target} content={t(VIEW_EDITOR_TARGETS[target].labelKey)}>
					<IconButton type='text' size='xs' disabled={isEditLocked}
						iconProps={{ name: VIEW_EDITOR_TARGETS[target].icon }}
						testId={`workflow-view-list-open-${target}-${row.original.step.id}`}
						onClick={() => onOpenEditor(row.original.step.id, target)} />
				</Tooltip>)}
		</span>,
	},
];
