import type { KeyboardEvent } from 'react';

const STEP_BY_KEY: Record<string, number> = { ArrowDown: 1, ArrowRight: 1, ArrowUp: -1, ArrowLeft: -1 };

/**
 * The ARIA radio-group keys: one tab stop (the checked option), arrows move to
 * and pick the next or previous option, wrapping at the ends.
 */
export const useRadioGroupKeys = <T extends string>(values: readonly T[], checked: T | null, onPick: (value: T) => void) => {
	const tabIndexOf = (value: T) => {
		const isTabStop = checked && values.includes(checked) ? value === checked : value === values[0];
		return isTabStop ? 0 : -1;
	};

	const onKeyDown = (event: KeyboardEvent<HTMLElement>) => {
		const step = STEP_BY_KEY[event.key];
		if (!step) return;
		const radios = [...event.currentTarget.querySelectorAll<HTMLElement>('[role="radio"]')];
		const from = radios.indexOf(document.activeElement as HTMLElement);
		if (from < 0) return;
		event.preventDefault();
		const to = (from + step + values.length) % values.length;
		radios[to]?.focus();
		onPick(values[to]);
	};

	return { tabIndexOf, onKeyDown };
};
