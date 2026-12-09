import type { ThemeMode } from '@shared/theme/types';

/**
 * Layer 1 for the OpenCelium design ("Workflow-Editor Ansichten" mockup): every role
 * the design names, as one finished value each. The CI themes take it value for value
 * (buildTheme's `design` option); themes built from seeds derive the same roles from
 * their palette instead and borrow only the brand-free ones below (shadows, scrim,
 * code colours).
 */
export type DesignPalette = {
	page: string;
	canvas: string;
	grid: string;
	surface: string;
	surface2: string;
	surface3: string;
	fg: string;
	muted: string;
	faint: string;
	line: string;
	lineStrong: string;
	edge: string;
	ring: string;
	accent: string;
	accentHover: string;
	accentActive: string;
	accentFg: string;
	accentWeak: string;
	teal: string;
	tealWeak: string;
	ok: string;
	okWeak: string;
	warn: string;
	warnWeak: string;
	err: string;
	errHover: string;
	errWeak: string;
	codeString: string;
	codeKeyword: string;
	codeNumber: string;
	codeKey: string;
	shadowSmall: string;
	shadow: string;
	scrim: string;
	/** The navigation rail: its surface, text and the picked item's fill and text. */
	side: string;
	sideFg: string;
	sideAct: string;
	sideActFg: string;
};

export const DESIGN_FONT = "'Open Sans', system-ui, -apple-system, 'Segoe UI', sans-serif";
export const DESIGN_MONO_FONT = "'JetBrains Mono', ui-monospace, Menlo, Consolas, monospace";

/* The palette of the "Workflow-Editor Ansichten" mockup, value for value. */
export const CI_DESIGN_PALETTE: Record<ThemeMode, DesignPalette> = {
	light: {
		page: '#e6e9ec',
		canvas: '#eef0f2',
		grid: '#c6cbd0',
		surface: '#ffffff',
		surface2: '#f6f7f9',
		surface3: '#e9ecef',
		fg: '#2c3d49',
		muted: '#6b7883',
		faint: '#a3acb4',
		line: '#dde1e5',
		lineStrong: '#c3c9cf',
		edge: '#b4b9be',
		ring: '#d3d6da',
		accent: '#007bff',
		accentHover: '#2b90ff',
		accentActive: '#0066d6',
		accentFg: '#ffffff',
		accentWeak: '#e5f1ff',
		teal: '#15779b',
		tealWeak: '#e2f0f5',
		ok: '#3f9b2f',
		okWeak: '#e7f4e3',
		warn: '#b26a00',
		warnWeak: '#fdf1df',
		err: '#d23b3b',
		errHover: '#e05555',
		errWeak: '#fbe7e7',
		codeString: '#b5452a',
		codeKeyword: '#7a3fb3',
		codeNumber: '#2b7a3d',
		codeKey: '#0a5f85',
		shadowSmall: '0 2px 8px rgba(44, 61, 73, 0.10)',
		shadow: '0 8px 28px rgba(44, 61, 73, 0.16)',
		scrim: 'rgba(20, 28, 36, 0.55)',
		side: '#2c3d49',
		sideFg: '#c9d3db',
		sideAct: '#007bff',
		sideActFg: '#ffffff',
	},
	dark: {
		page: '#10151b',
		canvas: '#151a21',
		grid: '#2c343e',
		surface: '#1b222c',
		surface2: '#212934',
		surface3: '#29323d',
		fg: '#e3e8ec',
		muted: '#9aa6b1',
		faint: '#5d6873',
		line: '#2f3944',
		lineStrong: '#404b57',
		edge: '#56606b',
		ring: '#3a4450',
		accent: '#4da3ff',
		accentHover: '#6db4ff',
		accentActive: '#3a8fe8',
		accentFg: '#06192e',
		accentWeak: '#15304f',
		teal: '#5bb7d8',
		tealWeak: '#173845',
		ok: '#78c96a',
		okWeak: '#1a3318',
		warn: '#f0b44c',
		warnWeak: '#33270f',
		err: '#f07070',
		errHover: '#f38a8a',
		errWeak: '#3a1818',
		codeString: '#f0a283',
		codeKeyword: '#c39af0',
		codeNumber: '#8fd49a',
		codeKey: '#7cc4e6',
		shadowSmall: '0 2px 8px rgba(0, 0, 0, 0.35)',
		shadow: '0 8px 28px rgba(0, 0, 0, 0.5)',
		scrim: 'rgba(0, 0, 0, 0.6)',
		side: '#1b2530',
		sideFg: '#aebbc6',
		sideAct: '#2f8cff',
		sideActFg: '#ffffff',
	},
};
