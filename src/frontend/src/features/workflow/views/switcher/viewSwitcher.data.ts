import type { IconName } from '@shared/ui/primitives/Icon/Icon.types';
import type { EditorWindowStyle } from '../workflowView.types';
import type { ShownLayout, ViewHighlight } from './viewSwitcherModel';

export const LAYOUT_ICON: Record<ShownLayout, IconName> = {
	flow: 'workflow',
	detail: 'layout-grid',
	swimlanes: 'rows',
	list: 'list',
	custom: 'sliders',
};

export const HIGHLIGHT_ICON: Record<ViewHighlight, IconName> = {
	data: 'bindings',
	versions: 'history',
};

export const WINDOW_STYLES: readonly EditorWindowStyle[] = ['modal', 'inspector', 'drawer', 'popover', 'focus'];
