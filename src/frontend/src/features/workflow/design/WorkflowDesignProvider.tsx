import { useLayoutEffect, type ReactNode } from 'react';
import { ConfigProvider, type ThemeConfig } from 'antd';

const EDITOR_ANTD_THEME: ThemeConfig = { components: { Tabs: { horizontalMargin: '0' } } };

/*
 * Colours and control styling come from the app theme. This only adds the editor's
 * own shapes: `.workflowDesign` goes on <body>, not on the page element, because the
 * context menu, dialogs and popovers the editor opens are portalled there.
 */
export function WorkflowDesignProvider({ children }: { children: ReactNode }) {
	useLayoutEffect(() => {
		document.body.classList.add('workflowDesign');
		return () => document.body.classList.remove('workflowDesign');
	}, []);

	return <ConfigProvider theme={EDITOR_ANTD_THEME}>{children}</ConfigProvider>;
}
