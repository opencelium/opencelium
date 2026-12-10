import { beforeEach, describe, expect, it, vi } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import type { ReactElement } from 'react'
import type { EntityDefinition, UpdateActionConfig } from '@/engine/entity/EntityDefinition'
import { useEntityUpdateOpener } from './useEntityUpdateOpener'

type Opened = { testId?: string; title?: unknown; content: ReactElement<{ isConfigured?: boolean; onUnlock?: () => void }> }

const mocks = vi.hoisted(() => ({
    masterPassword: '',
    isConfigured: true,
    opened: [] as Opened[],
    closed: [] as string[],
}))

vi.mock('react-router-dom', () => ({
    useNavigate: () => vi.fn(),
    useLocation: () => ({ pathname: '/invoker', search: '' }),
}))
vi.mock('@shared/ui/dialog/useDialog', () => ({
    useDialog: () => ({
        open: (options: Opened) => { mocks.opened.push(options); return `d${mocks.opened.length}` },
        closeById: (id: string) => { mocks.closed.push(id) },
    }),
}))
vi.mock('@/engine/entity/runtime/genererics/EntityDialogContent', () => ({ EntityDialogContent: () => null }))
vi.mock('@shared/i18n/hooks/useI18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('@features/master-password', () => ({
    MASTER_PASSWORD_DIALOG_WIDTH: 520,
    MasterPasswordUnlockContent: () => null,
    useMasterPasswordStore: { getState: () => ({ masterPassword: mocks.masterPassword }) },
    checkMasterPasswordExistsRaw: async () => mocks.isConfigured,
}))

const entity = (requiresMasterPassword: boolean) => ({
    name: 'invoker',
    wizard: { modes: { update: { header: 'invoker.header', requiresMasterPassword } } },
}) as unknown as EntityDefinition

const open = (requiresMasterPassword: boolean) => {
    const { result } = renderHook(() => useEntityUpdateOpener())
    result.current(entity(requiresMasterPassword), {} as UpdateActionConfig, { name: 'Snow' }, 'Snow')
}

describe('useEntityUpdateOpener master password', () => {
    beforeEach(() => {
        mocks.masterPassword = ''
        mocks.isConfigured = true
        mocks.opened = []
        mocks.closed = []
    })

    it('opens the wizard right away when the entity does not require the master password', () => {
        open(false)
        expect(mocks.opened.map(o => o.testId)).toEqual(['invoker-update-dialog'])
    })

    it('opens the wizard right away once unlocked', () => {
        mocks.masterPassword = 'secret'
        open(true)
        expect(mocks.opened.map(o => o.testId)).toEqual(['invoker-update-dialog'])
    })

    it('asks for the master password first, then opens the wizard', async () => {
        open(true)
        await waitFor(() => expect(mocks.opened.map(o => o.testId)).toEqual(['invoker-unlock-dialog']))
        expect(mocks.opened[0].content.props.isConfigured).toBe(true)

        mocks.opened[0].content.props.onUnlock?.()
        expect(mocks.closed).toEqual(['d1'])
        expect(mocks.opened.map(o => o.testId)).toEqual(['invoker-unlock-dialog', 'invoker-update-dialog'])
    })

    it('shows only the not-configured hint when no master password is configured', async () => {
        mocks.isConfigured = false
        open(true)
        await waitFor(() => expect(mocks.opened.map(o => o.testId)).toEqual(['invoker-unlock-dialog']))
        expect(mocks.opened[0].content.props.isConfigured).toBe(false)
    })
})
