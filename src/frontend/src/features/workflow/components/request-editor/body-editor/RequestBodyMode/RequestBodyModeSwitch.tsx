import { Segmented } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';

type RequestBodyMode = 'none' | 'body';

type Props = {
	hasBody: boolean;
	isDisabled?: boolean;
	testId: string;
	onChange: (hasBody: boolean) => void;
};

/** Sends the request without a body, or with one; `{}` is a body, an empty JSON object. */
export function RequestBodyModeSwitch({ hasBody, isDisabled, testId, onChange }: Props) {
	const { t } = useI18n('workflow');
	return (
		<Segmented<RequestBodyMode>
			value={hasBody ? 'body' : 'none'}
			disabled={isDisabled}
			data-testid={testId}
			aria-label={t('requestBody.label')}
			options={[
				{ value: 'none', label: t('requestBody.none') },
				{ value: 'body', label: t('requestBody.body') },
			]}
			onChange={(mode) => onChange(mode === 'body')}
		/>
	);
}
