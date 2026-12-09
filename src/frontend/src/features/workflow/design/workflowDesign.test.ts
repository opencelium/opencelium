import { describe, expect, it } from 'vitest';
import { WORKFLOW_PALETTE } from './workflowPalette';
import { buildWorkflowDesignVars } from './workflowDesignVars';
import { buildWorkflowAntdTheme } from './workflowAntdTheme';

describe('workflow design', () => {
	it('writes the same variables for light and dark', () => {
		const light = Object.keys(buildWorkflowDesignVars(WORKFLOW_PALETTE.light)).sort();
		const dark = Object.keys(buildWorkflowDesignVars(WORKFLOW_PALETTE.dark)).sort();
		expect(dark).toEqual(light);
	});

	it('points the app theme variables at the palette', () => {
		const vars = buildWorkflowDesignVars(WORKFLOW_PALETTE.light);
		expect(vars['--color-background-surface']).toBe('#ffffff');
		expect(vars['--color-action-primary']).toBe('#007bff');
		expect(vars['--color-border-subtle']).toBe('#dde1e5');
		expect(vars['--xy-background-color-default']).toBe('#eef0f2');
	});

	it('only writes custom properties with a value', () => {
		Object.entries(buildWorkflowDesignVars(WORKFLOW_PALETTE.dark)).forEach(([name, value]) => {
			expect(name.startsWith('--')).toBe(true);
			expect(value).not.toBe('');
		});
	});

	it('gives antd the palette accent and the dark ink on accent fills in dark mode', () => {
		const theme = buildWorkflowAntdTheme(WORKFLOW_PALETTE.dark, 'dark');
		expect(theme.token?.colorPrimary).toBe('#4da3ff');
		expect(theme.token?.colorTextLightSolid).toBe('#06192e');
	});
});
