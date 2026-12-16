import { act, renderHook } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { Connection, MethodWithId } from '../../../../types/connection';
import { useLegacyBodyReferenceGenerator } from './useLegacyBodyReferenceGenerator';

// The method sits in a loop over `i`; which methods it may read is not what is tested here.
vi.mock('../requestReferenceOptions', async (importOriginal) => ({
	...(await importOriginal<typeof import('../requestReferenceOptions')>()),
	getIteratorsForMethod: () => ['i'],
}));
vi.mock('./legacyBodyReferenceGenerator.utils', () => ({ getReferenceMethods: () => [] }));

const connection = { fromConnector: { method: [], operator: [] } } as unknown as Connection;
const currentMethod = { id: 'm1', index: '0_0', color: '#aabbcc' } as unknown as MethodWithId;

const renderGenerator = (value?: string) => {
	const onApply = vi.fn();
	const view = renderHook(() => useLegacyBodyReferenceGenerator({ connection, currentMethod, onApply, value }));
	return { ...view, onApply };
};

describe('useLegacyBodyReferenceGenerator, global source', () => {
	it('applies the reference with its path and starts over', () => {
		const { result, onApply } = renderGenerator();
		act(() => result.current.setGlobalReference('{{global.devices.new_devices[i].hostname}}'));
		expect(result.current.canApplyGlobal).toBe(true);
		act(() => result.current.applyGlobal());
		expect(onApply).toHaveBeenCalledWith('{{global.devices.new_devices[i].hostname}}');
		expect(result.current.globalReference).toBe('');
	});

	it('keeps the path of the chip being edited', () => {
		const { result } = renderGenerator('{{global.devices.new_devices[0]}}');
		expect(result.current.referenceType).toBe('global');
		expect(result.current.globalReference).toBe('{{global.devices.new_devices[0]}}');
	});

	it('does not apply while the typed path is not yet a path', () => {
		const { result, onApply } = renderGenerator();
		act(() => {
			result.current.setGlobalReference('{{global.devices}}');
			result.current.setIsGlobalPathPending(true);
		});
		expect(result.current.canApplyGlobal).toBe(false);
		act(() => result.current.applyGlobal());
		expect(onApply).not.toHaveBeenCalled();
	});

	it('does not apply a path through an iterator no loop around the method has', () => {
		const { result } = renderGenerator();
		act(() => result.current.setGlobalReference('{{global.devices.new_devices[j]}}'));
		expect(result.current.canApplyGlobal).toBe(false);
	});

	it('marks the shell so the path gets its own column', () => {
		const { result } = renderGenerator('{{global.devices}}');
		expect(result.current.shellClassName).toContain('bodyLegacyGeneratorShellGlobal');
	});
});
