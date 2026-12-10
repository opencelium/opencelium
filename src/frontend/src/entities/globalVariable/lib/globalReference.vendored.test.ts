import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { isGlobalReference } from './globalReference';

// The vendored JSON view keeps its own copy of the grammar for a body field that lists method and
// global references (`#c.(response).body.$.a;{{global.x}}`); when it lags behind, such a field is
// drawn as plain text instead of chips.
const vendored = readFileSync(resolve(__dirname, '../../../../libs/react-json-view/dist/main.js'), 'utf8');
const source = /var g=\/(.+?)\/,p=e\.split/.exec(vendored)?.[1];

const CASES = [
	'{{global.devices}}',
	'{{global.devices.new_devices}}',
	'{{global.devices.new_devices[0]}}',
	'{{global.devices.new_devices[i].hostname}}',
	"{{global.regions['eu-west'].url}}",
	'{{global.regions["eu west"].url}}',
	"{{global.regions['j']}}",
	'{{global.csv[k]~}}',
	'{{global.devices.new_devices[}}',
	'{{global.csv[k]~.next}}',
	'{{global.1devices}}',
	'{{global.devices.}}',
];

describe('vendored react-json-view global grammar', () => {
	it('is still where this test looks for it', () => {
		expect(source).toBeDefined();
	});

	it('joins a picked reference to the field through the host\'s merge', () => {
		// Without it the view appends only to a value with a method reference and overwrites a lone global.
		expect(vendored).toContain('s.merge?s.merge(a.value,p.innerText)');
	});

	it.each(CASES)('reads %s as the app does', (reference) => {
		expect(new RegExp(source ?? '$^').test(reference)).toBe(isGlobalReference(reference));
	});
});
