import { useState } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Button } from '@shared/ui/primitives/Button';
import { Input } from '@shared/ui/primitives/Input';

type Props = {
	existingNames: ReadonlySet<string>;
	onAdd: (name: string, value: string) => void;
	onCancel: () => void;
};

/** A new header's name and value; the name must be new, compared without case as HTTP does. */
export function HeaderAddRow({ existingNames, onAdd, onCancel }: Props) {
	const { t } = useI18n('workflow');
	const [name, setName] = useState('');
	const [value, setValue] = useState('');
	const trimmed = name.trim();
	const isTaken = [...existingNames].some((existing) => existing.toLowerCase() === trimmed.toLowerCase());
	const add = () => {
		if (trimmed && !isTaken) onAdd(trimmed, value);
	};

	return <div className='requestFieldsAddRow' data-testid='workflow-header-add-row'
		onKeyDown={(event) => {
			if (event.key === 'Enter') add();
			if (event.key === 'Escape') {
				event.stopPropagation();
				onCancel();
			}
		}}>
		<Input value={name} placeholder={t('headerFields.namePlaceholder')} error={isTaken}
			testId='workflow-header-add-name' onChange={(event) => setName(event.target.value)} />
		<Input value={value} placeholder={t('headerFields.valuePlaceholder')}
			testId='workflow-header-add-value' onChange={(event) => setValue(event.target.value)} />
		<span className='requestFieldsAddActions'>
			<Button type='primary' disabled={!trimmed || isTaken} onClick={add} testId='workflow-header-add-confirm'>
				{t('headerFields.add')}
			</Button>
			<Button onClick={onCancel} testId='workflow-header-add-cancel'>{t('actions.cancel')}</Button>
		</span>
	</div>;
}
