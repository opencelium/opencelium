import type { CSSProperties } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import type { EditorWindowStyle } from '../workflowView.types';
import { OpenAsOptions } from './OpenAsOptions';
import { HighlightOptions, LayoutOptions } from './ViewSwitcherOptions';
import type { ShownLayout, ViewHighlight, ViewHighlights, ViewLayout } from './viewSwitcherModel';

type Props = {
	style: CSSProperties;
	layout: ShownLayout;
	highlights: ViewHighlights;
	activeHighlights: ViewHighlight[];
	windowStyle: EditorWindowStyle;
	onSelectLayout: (layout: ViewLayout) => void;
	onToggleHighlight: (highlight: ViewHighlight) => void;
	onSelectWindowStyle: (style: EditorWindowStyle) => void;
	onOpenCustom: () => void;
};

/** Every choice applies at once and leaves the menu open, so several can be combined. */
export function ViewSwitcherMenu({ style, layout, highlights, activeHighlights, windowStyle, onSelectLayout,
	onToggleHighlight, onSelectWindowStyle, onOpenCustom }: Props) {
	const { t } = useI18n('workflow');
	const summary = [t(`views.switcher.layouts.${layout}`),
		...activeHighlights.map((highlight) => t(`views.switcher.highlightNames.${highlight}`))].join(' + ');

	return <div className='viewSwitcherMenu' style={style} role='dialog' aria-label={t('views.switcher.menuLabel')}
		data-testid='workflow-view-menu'>
		<div className='viewSwitcherColumns'>
			<div className='viewSwitcherColumn'>
				<LayoutOptions layout={layout} onSelect={onSelectLayout} />
				<div className='viewSwitcherDivider' />
				<HighlightOptions layout={layout} highlights={highlights} onToggle={onToggleHighlight} />
			</div>
			<div className='viewSwitcherColumnRule' />
			<OpenAsOptions windowStyle={windowStyle} onSelect={onSelectWindowStyle} />
		</div>
		<div className='viewSwitcherFooter'>
			<button type='button' className='viewSwitcherCustom' data-testid='workflow-view-custom' onClick={onOpenCustom}>
				<span aria-hidden='true'><Icon name='sliders' size={16} color='inherit' /></span>
				{t('views.switcher.custom')}
				<span className='viewSwitcherCustomHint'>{t('views.switcher.customHint')}</span>
			</button>
			<span className='viewSwitcherSummary' data-testid='workflow-view-summary'>
				{t('views.switcher.showing')}{' '}
				<strong>{summary} · {t(`editorWindow.styles.${windowStyle}`)}</strong>
			</span>
		</div>
	</div>;
}
