import { useId } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import { HIGHLIGHT_ICON, LAYOUT_ICON } from './viewSwitcher.data';
import { unavailableReasonOf, VIEW_HIGHLIGHTS, VIEW_LAYOUTS, type ShownLayout, type ViewHighlight,
	type ViewHighlights, type ViewLayout } from './viewSwitcherModel';
import { useRadioGroupKeys } from './useRadioGroupKeys';

type LayoutProps = { layout: ShownLayout; onSelect: (layout: ViewLayout) => void };

export function LayoutOptions({ layout, onSelect }: LayoutProps) {
	const { t } = useI18n('workflow');
	const headingId = useId();
	const checked = layout === 'custom' ? null : layout;
	const keys = useRadioGroupKeys(VIEW_LAYOUTS, checked, onSelect);
	return <div className='viewSwitcherGroup' role='radiogroup' aria-labelledby={headingId}
		onKeyDown={keys.onKeyDown}>
		<div className='viewSwitcherHeading' id={headingId}>{t('views.switcher.layout')}</div>
		{VIEW_LAYOUTS.map((value) => <button key={value} type='button' role='radio' aria-checked={value === layout}
			tabIndex={keys.tabIndexOf(value)} className='viewSwitcherRow' data-testid={`workflow-view-layout-${value}`}
			onClick={() => onSelect(value)}>
			<span className='viewSwitcherRowIcon' aria-hidden='true'><Icon name={LAYOUT_ICON[value]} size={18} color='inherit' /></span>
			<span className='viewSwitcherRowText'>
				<span className='viewSwitcherRowName'>{t(`views.switcher.layouts.${value}`)}</span>
				<span className='viewSwitcherRowDescription'>{t(`views.switcher.layoutDescriptions.${value}`)}</span>
			</span>
		</button>)}
	</div>;
}

type HighlightProps = { layout: ShownLayout; highlights: ViewHighlights; onToggle: (highlight: ViewHighlight) => void };

export function HighlightOptions({ layout, highlights, onToggle }: HighlightProps) {
	const { t } = useI18n('workflow');
	const headingId = useId();
	return <div className='viewSwitcherGroup' role='group' aria-labelledby={headingId}>
		<div className='viewSwitcherHeading' id={headingId}>{t('views.switcher.highlights')}</div>
		{VIEW_HIGHLIGHTS.map((highlight) => {
			const reason = unavailableReasonOf(layout, highlight);
			// A highlight the layout can't draw shows off but keeps its value for Flow.
			const isOn = !reason && highlights[highlight];
			return <button key={highlight} type='button' role='switch' aria-checked={isOn} disabled={!!reason}
				className='viewSwitcherRow' data-testid={`workflow-view-highlight-${highlight}`}
				onClick={() => onToggle(highlight)}>
				<span className='viewSwitcherRowIcon' aria-hidden='true'><Icon name={HIGHLIGHT_ICON[highlight]} size={18} color='inherit' /></span>
				<span className='viewSwitcherRowText'>
					<span className='viewSwitcherRowName'>{t(`views.switcher.highlightNames.${highlight}`)}</span>
					<span className='viewSwitcherRowDescription'>
						{t(reason ? `views.switcher.unavailable.${reason}` : `views.switcher.highlightDescriptions.${highlight}`)}
					</span>
				</span>
				<span className='viewSwitcherTrack' aria-hidden='true'><span className='viewSwitcherKnob' /></span>
			</button>;
		})}
	</div>;
}
