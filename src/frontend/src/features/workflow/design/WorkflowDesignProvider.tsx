import { useLayoutEffect, useMemo, type ReactNode } from 'react';
import { ConfigProvider } from 'antd';
import { useTheme } from '@shared/theme/hooks/useTheme';
import { WORKFLOW_PALETTE } from './workflowPalette';
import { buildWorkflowDesignVars } from './workflowDesignVars';
import { buildWorkflowAntdTheme } from './workflowAntdTheme';

/*
 * The variables go on <body>, not on the page element: the context menu, dialogs,
 * dropdowns and popovers the editor opens are portalled there and must look the same.
 * They are removed again when the editor unmounts, so the rest of the app keeps its theme.
 */
export function WorkflowDesignProvider({ children }: { children: ReactNode }) {
	const { themeMode } = useTheme();
	const palette = WORKFLOW_PALETTE[themeMode];
	const antdTheme = useMemo(() => buildWorkflowAntdTheme(palette, themeMode), [palette, themeMode]);

	useLayoutEffect(() => {
		const { body } = document;
		const vars = buildWorkflowDesignVars(palette);
		Object.entries(vars).forEach(([name, value]) => body.style.setProperty(name, value));
		body.classList.add('workflowDesign');
		return () => {
			Object.keys(vars).forEach((name) => body.style.removeProperty(name));
			body.classList.remove('workflowDesign');
		};
	}, [palette]);

	return <ConfigProvider theme={antdTheme}>{children}</ConfigProvider>;
}
