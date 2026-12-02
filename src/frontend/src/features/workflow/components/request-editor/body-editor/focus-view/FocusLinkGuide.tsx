import { useI18n } from '@shared/i18n/hooks/useI18n';
import { focusTextPrefix, type FocusProperty } from './focusTexts';

const STEPS = ['drag', 'click', 'transform'] as const;

/** How linking works in focus mode, as plain text above the columns. */
export function FocusLinkGuide({ messageProperty }: { messageProperty: FocusProperty }) {
	const { t } = useI18n('workflow');
	const prefix = focusTextPrefix(messageProperty);
	return <div className='bodyFocusGuide' data-testid='workflow-focus-guide'>
		<p>{STEPS.map((step) => t(`${prefix}.guide.${step}`)).join(' ')}</p>
		<p>{t('bodyFields.focus.guide.loop')}</p>
	</div>;
}
