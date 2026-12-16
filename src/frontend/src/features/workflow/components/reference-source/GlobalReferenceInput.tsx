import { useState } from 'react';
import { Input } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import { GlobalVariableSelect } from '@entities/globalVariable/ui/picker/GlobalVariableSelect';
import {
	buildGlobalReference,
	getStrayIterators,
	isGlobalPath,
	normalizeGlobalPath,
	parseGlobalReference,
} from '@entities/globalVariable/lib/globalReference';

type Props = {
	/** The reference as it stands, `{{global.devices.new_devices}}`; empty before a variable is picked. */
	value: string;
	/** The iterators of the loops around the reference, outermost first. */
	iterators: readonly string[];
	popupZIndex?: number;
	selectTestId: string;
	pathTestId: string;
	selectClassName?: string;
	pathClassName?: string;
	size?: 'middle' | 'large';
	/** Also offers script variables; a script has no value to walk, so it takes no path. */
	canPickScripts?: boolean;
	onChange: (reference: string) => void;
	/** Whether the path field holds text that is not yet a path, which `value` therefore lacks. */
	onPendingChange?: (isPending: boolean) => void;
	/** Enter in the path field, for a host that applies the reference on its own action. */
	onSubmit?: () => void;
};

/**
 * A global reference built from the variable and the path into its value. `{{global.devices}}` is
 * the whole value, `{{global.devices.new_devices}}` a field of it, and
 * `{{global.devices.new_devices[i].hostname}}` a property of the element the loop `i` stands on.
 *
 * The path is kept as typed while it is being written and only reaches the reference once it is
 * one a run can walk: a half-typed `.new_devices[` no longer reads as a reference, and the host
 * would keep it as text. An invalid path is marked and dropped on blur. A path through an iterator
 * no surrounding loop has is kept but marked: a run could not fill it in.
 */
export function GlobalReferenceInput({ value, iterators, popupZIndex, selectTestId, pathTestId, selectClassName,
	pathClassName, size, canPickScripts = false, onChange, onPendingChange, onSubmit }: Props) {
	const { t } = useI18n('workflow');
	const parsed = parseGlobalReference(value);
	const name = parsed?.name;
	const path = parsed?.path ?? '';
	const [draft, setDraft] = useState(path);
	const [isEditing, setIsEditing] = useState(false);
	const [isScript, setIsScript] = useState(false);
	// A host that applies on Enter clears the reference while the field still has focus.
	const shown = isEditing && name ? draft : path;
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
		const isComplete = isGlobalPath(next);
		onPendingChange?.(!isComplete);
		if (name && isComplete) onChange(buildGlobalReference(name, next));
	};

	const pickVariable = (picked: string, isPickedScript: boolean) => {
		setIsScript(isPickedScript);
		onChange(buildGlobalReference(picked, isPickedScript ? '' : path));
	};

	return (
		<>
			<GlobalVariableSelect
				className={selectClassName}
				value={name}
				size={size}
				canPickScripts={canPickScripts}
				popupZIndex={popupZIndex}
				testId={selectTestId}
				onChange={(picked, item) => pickVariable(picked, item?.kind === 'SCRIPT')}
			/>
			<Tooltip content={tooltip} zIndex={popupZIndex === undefined ? undefined : popupZIndex + 1}>
				<Input
					className={pathClassName}
					placeholder={t('placeholders.globalPath')}
					aria-label={t('placeholders.globalPathHint')}
					value={shown}
					disabled={!name || isScript}
					status={isValid ? undefined : 'error'}
					aria-invalid={!isValid}
					data-testid={pathTestId}
					onFocus={() => { setDraft(path); setIsEditing(true); }}
					onBlur={() => { setIsEditing(false); onPendingChange?.(false); }}
					onChange={(event) => editPath(event.target.value)}
					onPressEnter={onSubmit}
				/>
			</Tooltip>
		</>
	);
}
