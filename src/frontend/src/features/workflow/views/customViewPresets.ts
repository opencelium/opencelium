import type { CustomViewConfig, CustomViewPreset } from './workflowView.types';

export const CUSTOM_VIEW_PRESETS: Record<CustomViewPreset, CustomViewConfig> = {
	standard: {
		shape: 'card',
		content: { logo: true, verb: true, url: true, links: true, comments: false },
		coloring: 'system', density: 'normal', direction: 'horizontal', edges: 'flow',
	},
	review: {
		shape: 'card',
		content: { logo: true, verb: true, url: false, links: true, comments: true },
		coloring: 'system', density: 'normal', direction: 'horizontal', edges: 'flow-and-links',
	},
	operations: {
		shape: 'pill',
		content: { logo: true, verb: false, url: false, links: false, comments: false },
		coloring: 'status', density: 'normal', direction: 'horizontal', edges: 'flow',
	},
	compact: {
		shape: 'pill',
		content: { logo: true, verb: true, url: false, links: false, comments: false },
		coloring: 'system', density: 'compact', direction: 'vertical', edges: 'flow',
	},
};

export const CUSTOM_VIEW_PRESET_ORDER: CustomViewPreset[] = ['standard', 'review', 'operations', 'compact'];

export const sameCustomViewConfig = (left: CustomViewConfig, right: CustomViewConfig) =>
	left.shape === right.shape && left.coloring === right.coloring && left.density === right.density
	&& left.direction === right.direction && left.edges === right.edges
	&& (Object.keys(left.content) as (keyof CustomViewConfig['content'])[])
		.every((key) => left.content[key] === right.content[key]);

/** The preset the config still matches, so the panel can mark it — or null once edited. */
export const matchCustomViewPreset = (config: CustomViewConfig): CustomViewPreset | null =>
	CUSTOM_VIEW_PRESET_ORDER.find((preset) => sameCustomViewConfig(CUSTOM_VIEW_PRESETS[preset], config)) ?? null;
