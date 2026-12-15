import { useId } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import type { EditorWindowStyle } from '../workflowView.types';
import { WINDOW_STYLES } from './viewSwitcher.data';
import { useRadioGroupKeys } from './useRadioGroupKeys';

type Props = { windowStyle: EditorWindowStyle; onSelect: (style: EditorWindowStyle) => void };

/** How a step's editors open, each with a small picture of where the window sits. */
export function OpenAsOptions({ windowStyle, onSelect }: Props) {
	const { t } = useI18n('workflow');
	const headingId = useId();
	const keys = useRadioGroupKeys(WINDOW_STYLES, windowStyle, onSelect);
	return <div className='viewSwitcherGroup viewSwitcherOpenAs' role='radiogroup' aria-labelledby={headingId}
		onKeyDown={keys.onKeyDown}>
		<div className='viewSwitcherHeading' id={headingId}>{t('views.switcher.openStepsAs')}</div>
		{WINDOW_STYLES.map((style) => <button key={style} type='button' role='radio' aria-checked={style === windowStyle}
			tabIndex={keys.tabIndexOf(style)} className='viewSwitcherRow viewSwitcherStyleRow'
			data-testid={`workflow-view-open-as-${style}`} onClick={() => onSelect(style)}>
			<span className={`viewSwitcherThumb viewSwitcherThumb--${style}`} aria-hidden='true'>
				<span /><span /><span />
			</span>
			<span className='viewSwitcherRowText'>
				<span className='viewSwitcherRowName'>{t(`editorWindow.styles.${style}`)}</span>
				<span className='viewSwitcherRowDescription'>{t(`views.switcher.styleDescriptions.${style}`)}</span>
			</span>
			{style === windowStyle && <span className='viewSwitcherCheck' aria-hidden='true'>
				<Icon name='check' size={16} color='inherit' />
			</span>}
		</button>)}
	</div>;
}
