import { useRef, useState, type CSSProperties, type KeyboardEvent } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Icon } from '@shared/ui/primitives/Icon';
import { useDismissOnOutsidePress } from '../../editor-window/useDismissOnOutsidePress';
import { HIGHLIGHT_ICON, LAYOUT_ICON } from './viewSwitcher.data';
import { useViewSwitcher } from './useViewSwitcher';
import { ViewSwitcherMenu } from './ViewSwitcherMenu';

const MENU_WIDTH = 664;

type Props = {
	/** The data-flow highlight is the binding lens; its open state belongs to the page. */
	isLensOpen: boolean;
	onToggleLens: () => void;
};

/** One button naming the whole view (layout, highlights, how steps open) and the menu that changes it. */
export function WorkflowViewSwitcher({ isLensOpen, onToggleLens }: Props) {
	const { t } = useI18n('workflow');
	const view = useViewSwitcher({ isLensOpen, onToggleLens });
	// The button's width follows its label, so the header moves it as choices change;
	// the menu stays where it opened, under the pointer that is making those choices.
	const [anchor, setAnchor] = useState<CSSProperties | null>(null);
	const isOpen = !!anchor;
	const rootRef = useRef<HTMLDivElement>(null);
	const buttonRef = useRef<HTMLButtonElement>(null);

	const open = () => {
		const rect = buttonRef.current?.getBoundingClientRect();
		if (!rect) return;
		setAnchor({ top: rect.bottom + 8, left: Math.max(16, Math.min(rect.left, window.innerWidth - MENU_WIDTH - 16)) });
	};
	const close = () => {
		setAnchor(null);
		buttonRef.current?.focus();
	};
	useDismissOnOutsidePress(rootRef, isOpen, close);

	const handleKeyDown = (event: KeyboardEvent) => {
		if (event.key !== 'Escape' || !isOpen) return;
		event.stopPropagation();
		close();
	};

	return <div className='viewSwitcher' ref={rootRef} onKeyDown={handleKeyDown}>
		<button ref={buttonRef} type='button' className={`viewSwitcherButton${isOpen ? ' viewSwitcherButton--open' : ''}`}
			aria-haspopup='dialog' aria-expanded={isOpen} data-testid='workflow-view-switcher'
			onClick={() => (isOpen ? close() : open())}>
			<span className='viewSwitcherButtonIcon' aria-hidden='true'>
				<Icon name={LAYOUT_ICON[view.layout]} size={16} color='inherit' />
			</span>
			<span className='viewSwitcherButtonLayout'>{t(`views.switcher.layouts.${view.layout}`)}</span>
			{view.activeHighlights.map((highlight) => <span key={highlight} className='viewSwitcherChip'
				data-testid={`workflow-view-chip-${highlight}`}>
				<span aria-hidden='true'><Icon name={HIGHLIGHT_ICON[highlight]} size={12} color='inherit' /></span>
				{t(`views.switcher.highlightNames.${highlight}`)}
			</span>)}
			<span className='viewSwitcherButtonRule' aria-hidden='true' />
			<span className='viewSwitcherButtonOpenAs'>
				{t('views.switcher.openAs')} <strong>{t(`editorWindow.styles.${view.windowStyle}`)}</strong>
			</span>
			<span className='viewSwitcherChevron' aria-hidden='true'><Icon name='chevron-down' size={14} color='inherit' /></span>
		</button>
		{anchor && <ViewSwitcherMenu style={anchor} layout={view.layout} highlights={view.highlights}
			activeHighlights={view.activeHighlights} windowStyle={view.windowStyle}
			onSelectLayout={view.selectLayout} onToggleHighlight={view.toggleHighlight}
			onSelectWindowStyle={view.setWindowStyle}
			onOpenCustom={() => {
				view.selectLayout('custom');
				close();
			}} />}
	</div>;
}
