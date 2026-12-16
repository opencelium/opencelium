import { useEffect } from 'react'

export const FULLSCREEN_DIALOG_OPEN_CLASS = 'oc-fullscreen-dialog-open'

let openCount = 0

/**
 * Marks <body> while at least one fullscreen dialog is open, so overlays that sit
 * above all dialogs on purpose (the onboarding pill) can step aside via CSS.
 */
export function useFullscreenDialogMarker(isActive: boolean): void {
    useEffect(() => {
        if (!isActive) return
        openCount += 1
        document.body.classList.add(FULLSCREEN_DIALOG_OPEN_CLASS)
        return () => {
            openCount -= 1
            if (openCount === 0) document.body.classList.remove(FULLSCREEN_DIALOG_OPEN_CLASS)
        }
    }, [isActive])
}
