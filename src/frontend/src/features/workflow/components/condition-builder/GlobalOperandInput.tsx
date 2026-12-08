import { useState } from 'react';
import { Input } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import { GlobalVariableSelect } from '@entities/globalVariable/ui/picker/GlobalVariableSelect';
import {
	buildGlobalReference,
	isGlobalPath,
	normalizeGlobalPath,
	parseGlobalReference,
} from '@entities/globalVariable/lib/globalReference';
import { getStrayIterators } from './conditionBuilder.utils';

/**
 * A global operand of a rule: the variable, and the path into its value. `{{global.devices}}` is
 * the whole value, `{{global.devices.new_devices}}` a field of it, and
 * `{{global.devices.new_devices[i].hostname}}` a property of the element the loop `i` stands on.
 *
 * The path is kept as typed while it is being written and only reaches the rule once it is one a
 * run can walk: a half-typed `.new_devices[` no longer reads as a reference, and the rule would
 * save the operand as the text of the reference. An invalid path is marked and dropped on blur.
 * A path through an iterator no enclosing loop has is kept but marked, and the rule cannot be saved.
 */
export function GlobalOperandInput({ value, side, iterators, popupZIndex, onChange }: {
	value: string;
	side: 'left' | 'right';
	/** The iterators of the loops around the operator, outermost first. */
	iterators: readonly string[];
	popupZIndex?: number;
	onChange: (reference: string) => void;
}) {
	const { t } = useI18n('workflow');
	const parsed = parseGlobalReference(value);
	const name = parsed?.name;
	const path = parsed?.path ?? '';
	const [draft, setDraft] = useState(path);
	const [isEditing, setIsEditing] = useState(false);
	const shown = isEditing ? draft : path;
	const shownPath = normalizeGlobalPath(shown);
	const isWalkable = isGlobalPath(shownPath);
	const strayIterators = name && isWalkable
		? getStrayIterators(buildGlobalReference(name, shownPath), iterators)
		: [];
	const isValid = isWalkable && strayIterators.length === 0;
	const tooltip = strayIterators.length > 0
		? t('placeholders.globalPathStrayIterator', { iterators: strayIterators.map((iterator) => `[${iterator}]`).join(', ') })
		: t('placeholders.globalPathHint');

	const editPath = (text: string) => {
		setDraft(text);
		const next = normalizeGlobalPath(text);
		if (name && isGlobalPath(next)) onChange(buildGlobalReference(name, next));
	};

	return (
		<>
			<GlobalVariableSelect
				value={name}
				popupZIndex={popupZIndex}
				testId={`workflow-condition-global-${side}`}
				onChange={(picked) => onChange(buildGlobalReference(picked, path))}
			/>
			<Tooltip content={tooltip} zIndex={popupZIndex === undefined ? undefined : popupZIndex + 1}>
				<Input
					className="conditionGlobalPath"
					placeholder={t('placeholders.globalPath')}
					aria-label={t('placeholders.globalPathHint')}
					value={shown}
					disabled={!name}
					status={isValid ? undefined : 'error'}
					aria-invalid={!isValid}
					data-testid={`workflow-condition-global-path-${side}`}
					onFocus={() => { setDraft(path); setIsEditing(true); }}
					onBlur={() => setIsEditing(false)}
					onChange={(event) => editPath(event.target.value)}
				/>
			</Tooltip>
		</>
	);
}
