import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MasterPasswordGate } from './MasterPasswordGate'

const mocks = vi.hoisted(() => ({ masterPassword: '', isConfigured: true }))

vi.mock('@features/master-password/model/masterPasswordStore', () => ({
    useMasterPasswordStore: () => ({ masterPassword: mocks.masterPassword }),
}))
vi.mock('@features/master-password/model/checkMasterPasswordExists', () => ({
    checkMasterPasswordExistsRaw: async () => mocks.isConfigured,
}))
vi.mock('@features/master-password/ui/MasterPasswordDialog', () => ({
    MasterPasswordDialog: () => <div data-testid="unlock" />,
}))
vi.mock('@shared/ui/primitives/Loading/Loading', () => ({ Loading: () => <div data-testid="loading" /> }))

const renderGate = (notConfigured?: React.ReactNode) => render(
    <MasterPasswordGate notConfigured={notConfigured}><div data-testid="content" /></MasterPasswordGate>,
)

describe('MasterPasswordGate', () => {
    beforeEach(() => {
        mocks.masterPassword = ''
        mocks.isConfigured = true
    })

    it('asks for the master password when one is configured', async () => {
        renderGate(<div data-testid="not-configured" />)
        expect(await screen.findByTestId('unlock')).toBeInTheDocument()
        expect(screen.queryByTestId('content')).not.toBeInTheDocument()
    })

    it('renders the content once unlocked', () => {
        mocks.masterPassword = 'secret'
        renderGate(<div data-testid="not-configured" />)
        expect(screen.getByTestId('content')).toBeInTheDocument()
    })

    it('renders the content when none is configured and no notConfigured slot is given', async () => {
        mocks.isConfigured = false
        renderGate()
        expect(await screen.findByTestId('content')).toBeInTheDocument()
    })

    it('shows notConfigured instead of the content when none is configured', async () => {
        mocks.isConfigured = false
        renderGate(<div data-testid="not-configured" />)
        expect(await screen.findByTestId('not-configured')).toBeInTheDocument()
        expect(screen.queryByTestId('content')).not.toBeInTheDocument()
    })
})
