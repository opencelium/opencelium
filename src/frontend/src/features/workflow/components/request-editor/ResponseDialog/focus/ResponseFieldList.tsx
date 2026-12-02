import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Empty } from '@shared/ui/primitives/Empty';
import { Icon } from '@shared/ui/primitives/Icon';
import { startResponseFieldDrag } from './responseFieldDrag';
import type { ResponseFieldRow } from './responseFieldRows';

type Props = {
	rows: ResponseFieldRow[];
	selectedKey: string | null;
	onSelect: (row: ResponseFieldRow) => void;
	emptyText: string;
	/** Rows can be dragged onto a later step's field, which links them. */
	canDrag: boolean;
};

/** The response's fields, indented by depth, each with how many places read it; dragged to link one. */
export function ResponseFieldList({ rows, selectedKey, onSelect, emptyText, canDrag }: Props) {
	const { t } = useI18n('workflow');
	if (!rows.length) return <Empty description={emptyText} />;
	return <div className='responseFieldList' role='listbox' data-testid='workflow-response-fields'>
		{rows.map((row) => {
			const isSelected = row.key === selectedKey;
			const isDraggable = canDrag && !!row.segments;
			return <div key={row.key} role='option' aria-selected={isSelected} tabIndex={0}
				className={`responseFieldRow${isSelected ? ' responseFieldRow--selected' : ''}${row.isMissing ? ' responseFieldRow--missing' : ''}`}
				style={{ paddingLeft: 10 + row.depth * 16 }} data-testid={`workflow-response-field-${row.key || '$'}`}
				draggable={isDraggable}
				onDragStart={isDraggable ? (event) => {
					onSelect(row);
					startResponseFieldDrag(event, row.key);
				} : undefined}
				onClick={() => onSelect(row)}
				onKeyDown={(event) => {
					if (event.key !== 'Enter' && event.key !== ' ') return;
					event.preventDefault();
					onSelect(row);
				}}>
				<span className='responseFieldName'>{row.label}</span>
				{row.kind !== 'value' && <span className='responseFieldKind'>{row.kind === 'array' ? '[ ]' : '{ }'}</span>}
				{row.isMissing && <span className='responseFieldMissing'>{t('responseFields.notInSample')}</span>}
				{row.example && <span className='responseFieldExample'>{row.example}</span>}
				{row.usages.length > 0 && <span className='workflowViewBadge workflowViewBadge--link responseFieldUsedBy'>
					<Icon name='link' size={10} color='inherit' />{t('responseFields.usedByCount', { count: row.usages.length })}
				</span>}
			</div>;
		})}
	</div>;
}
