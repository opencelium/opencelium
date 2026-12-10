import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import type { ReactNode } from 'react'
import { InvokerXmlEditAction } from './InvokerXmlEditAction'
import type { CustomActionContext } from '@/engine/entity/EntityDefinition'

const mocks = vi.hoisted(() => ({
    masterPassword: '',
    isConfigured: true,
    fetchInvokerXml: vi.fn(async () => '<invoker/>'),
}))

vi.mock('@features/master-password', () => ({
    useMasterPasswordStore: { getState: () => ({ masterPassword: mocks.masterPassword }) },
    checkMasterPasswordExistsRaw: async () => mocks.isConfigured,
}))
vi.mock('@entities/invoker/lib/editInvokerXml', () => ({ fetchInvokerXml: mocks.fetchInvokerXml }))
vi.mock('@entities/invoker/lib/uploadInvoker', () => ({ saveInvokerXml: vi.fn() }))
vi.mock('@shared/i18n/hooks/useI18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('@shared/ui/primitives/IconButton', () => ({
    IconButton: ({ onClick, testId }: { onClick?: () => void; testId?: string }) => <button data-testid={testId} onClick={onClick} />,
}))
vi.mock('@shared/ui/primitives/Tooltip', () => ({ Tooltip: ({ children }: { children?: ReactNode }) => <>{children}</> }))
vi.mock('@entities/invoker/components/InvokerXmlUnlockDialog', () => ({
    InvokerXmlUnlockDialog: ({ onUnlock, isConfigured }: { onUnlock: () => void; isConfigured: boolean }) =>
        isConfigured ? <button data-testid="unlock" onClick={onUnlock} /> : <div data-testid="not-configured" />,
}))
vi.mock('@entities/invoker/components/InvokerXmlEditorDialog', () => ({
    InvokerXmlEditorDialog: () => <div data-testid="xml-editor" />,
}))

const renderAction = () => render(
    <InvokerXmlEditAction {...({ rowId: 'Snow', testId: 'edit-xml', isFirstRow: false } as CustomActionContext)} />,
)

describe('InvokerXmlEditAction master password', () => {
    beforeEach(() => {
        mocks.masterPassword = ''
        mocks.isConfigured = true
        mocks.fetchInvokerXml.mockClear()
    })

    it('asks for the master password before the XML is loaded', async () => {
        renderAction()
        fireEvent.click(screen.getByTestId('edit-xml'))

        expect(await screen.findByTestId('unlock')).toBeInTheDocument()
        expect(mocks.fetchInvokerXml).not.toHaveBeenCalled()

        fireEvent.click(screen.getByTestId('unlock'))
        expect(await screen.findByTestId('xml-editor')).toBeInTheDocument()
        expect(mocks.fetchInvokerXml).toHaveBeenCalledWith('Snow')
    })

    it('opens the editor right away once unlocked', async () => {
        mocks.masterPassword = 'secret'
        renderAction()
        fireEvent.click(screen.getByTestId('edit-xml'))

        expect(await screen.findByTestId('xml-editor')).toBeInTheDocument()
        expect(screen.queryByTestId('unlock')).not.toBeInTheDocument()
    })

    it('explains how to configure one instead of opening the editor when no master password is configured', async () => {
        mocks.isConfigured = false
        renderAction()
        fireEvent.click(screen.getByTestId('edit-xml'))

        expect(await screen.findByTestId('not-configured')).toBeInTheDocument()
        expect(screen.queryByTestId('unlock')).not.toBeInTheDocument()
        expect(screen.queryByTestId('xml-editor')).not.toBeInTheDocument()
        expect(mocks.fetchInvokerXml).not.toHaveBeenCalled()
    })
})
