import { renderHook } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { FULLSCREEN_DIALOG_OPEN_CLASS, useFullscreenDialogMarker } from './useFullscreenDialogMarker'

const isMarked = () => document.body.classList.contains(FULLSCREEN_DIALOG_OPEN_CLASS)

describe('useFullscreenDialogMarker', () => {
    it('marks the body only while a fullscreen dialog is open', () => {
        const { rerender, unmount } = renderHook(({ active }) => useFullscreenDialogMarker(active), {
            initialProps: { active: false },
        })
        expect(isMarked()).toBe(false)
        rerender({ active: true })
        expect(isMarked()).toBe(true)
        rerender({ active: false })
        expect(isMarked()).toBe(false)
        unmount()
    })

    it('keeps the mark until the last of several fullscreen dialogs closes', () => {
        const first = renderHook(() => useFullscreenDialogMarker(true))
        const second = renderHook(() => useFullscreenDialogMarker(true))
        first.unmount()
        expect(isMarked()).toBe(true)
        second.unmount()
        expect(isMarked()).toBe(false)
    })
})
