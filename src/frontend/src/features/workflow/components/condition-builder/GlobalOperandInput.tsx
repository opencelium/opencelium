import { useState } from 'react';
import { Input } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { GlobalVariableSelect } from '@entities/globalVariable/ui/picker/GlobalVariableSelect';
import {
	buildGlobalReference,
	isGlobalPath,
	normalizeGlobalPath,
	parseGlobalReference,
} from '@entities/globalVariable/lib/globalReference';

/**
 * A global operand of a rule: the variable, and the path into its value. `{{global.devices}}` is
 * the whole value, `{{global.devices.new_devices}}` a field of it, and
 * `{{global.devices.new_devices[i].hostname}}` a property of the element the loop `i` stands on.
 *
 * The path is kept as typed while it is being written and only reaches the rule once it is one a
 * run can walk: a half-typed `.new_devices[` no longer reads as a reference, and the rule would
 * save the operand as the text of the reference. An invalid path is marked and dropped on blur.
 */
export function GlobalOperandInput({ value, side, popupZIndex, onChange }: {
	value: string;
	side: 'left' | 'right';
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
	const isValid = isGlobalPath(normalizeGlobalPath(shown));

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
			<Input
				className="conditionGlobalPath"
				placeholder={t('placeholders.globalPath')}
				title={t('placeholders.globalPathHint')}
				value={shown}
				disabled={!name}
				status={isValid ? undefined : 'error'}
				aria-invalid={!isValid}
				data-testid={`workflow-condition-global-path-${side}`}
				onFocus={() => { setDraft(path); setIsEditing(true); }}
				onBlur={() => setIsEditing(false)}
				onChange={(event) => editPath(event.target.value)}
			/>
		</>
	);
}
