import React, { useEffect, useState } from 'react'
import { Typography } from '@shared/ui/primitives/Typography'
import { Loading } from '@shared/ui/primitives/Loading/Loading'
import { useMasterPasswordStore } from '@features/master-password/model/masterPasswordStore'
import { checkMasterPasswordExistsRaw } from '@features/master-password/model/checkMasterPasswordExists'
import { MasterPasswordDialog } from '@features/master-password/ui/MasterPasswordDialog'

type MasterPasswordGateProps = {
    children: React.ReactNode
    title?: React.ReactNode
    label?: string
    info?: { title: string; content: string }
    /** Inline placement inside a panel: no reserved height, tight padding. */
    isCompact?: boolean
    /**
     * Shown instead of `children` when no master password is configured on the backend.
     * Leave it out to render `children` in that case (nothing to unlock).
     */
    notConfigured?: React.ReactNode
}

/**
 * Renders `children` only once a master password has been entered; otherwise
 * shows the unlock prompt. Reuse to put any sensitive view behind the master
 * password (connector credentials, system configuration, …).
 *
 * The unlock prompt itself only appears when a master password is actually
 * configured on the backend — if none exists, there is nothing to unlock, so
 * `children` render directly, unless `notConfigured` is given: then that is shown
 * instead, for views that must not open without a master password.
 */
export const MasterPasswordGate: React.FC<MasterPasswordGateProps> = ({ children, title, label, info, isCompact, notConfigured }) => {
    const { masterPassword } = useMasterPasswordStore()
    const [existsState, setExistsState] = useState<'loading' | boolean>('loading')

    useEffect(() => {
        if (masterPassword) return
        let cancelled = false
        void (async () => {
            const exists = await checkMasterPasswordExistsRaw()
            if (cancelled) return
            setExistsState(exists)
        })()
        return () => {
            cancelled = true
        }
    }, [masterPassword])

    if (masterPassword) {
        return <>{children}</>
    }

    if (existsState === 'loading') {
        return (
            <div style={{ display: 'flex', justifyContent: 'center', padding: 24 }}>
                <Loading />
            </div>
        )
    }

    if (existsState === false) {
        return <>{notConfigured ?? children}</>
    }

    return (
        <div
            style={{
                display: 'flex',
                flexDirection: 'column',
                alignItems: 'center',
                justifyContent: 'center',
                gap: isCompact ? 12 : 16,
                minHeight: isCompact ? undefined : 320,
                padding: isCompact ? '12px 0' : 24,
            }}
        >
            {title && (
                <Typography variant="subtitle" isSubtle>
                    {title}
                </Typography>
            )}
            <MasterPasswordDialog label={label} info={info} />
        </div>
    )
}
