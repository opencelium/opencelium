import type { ReactNode } from 'react'
import { render, screen } from '@testing-library/react'
import { beforeEach, expect, it, vi } from 'vitest'
import { CoreWorkflow, type CoreSession } from '@entities/coreWorkflows/context'
import { useLiveConnectorStatus } from '@entities/connector/socket/useLiveConnectorStatus'
import { ConnectorMethodNodeContent } from './ConnectorMethodNodeContent'
vi.mock('@entities/connector/socket/useLiveConnectorStatus', () => ({ useLiveConnectorStatus: vi.fn() }))
vi.mock('@shared/ui/primitives/Icon', () => ({ Icon: () => null }))
vi.mock('@shared/ui/primitives/Tooltip', () => ({ Tooltip: ({ children }: { children: ReactNode }) => children }))
vi.mock('../AggregatorBadge/AggregatorBadge', () => ({ AggregatorBadge: () => null }))
vi.mock('../MethodColorBadge/MethodColorBadge', () => ({ MethodColorBadge: () => null }))
vi.mock('./ConnectorStatusBadge', () => ({ ConnectorStatusBadge: () => <span>status</span> }))
const data = { kind: 'connector' as const, title: 'Example', connector: { connectorId: 12, title: 'Example', status: 'UNKNOWN' as const } }
beforeEach(() => vi.mocked(useLiveConnectorStatus).mockClear())
it('keeps legacy live connector status enabled', () => {
    render(<ConnectorMethodNodeContent id="a" data={data} suppressTooltip={false} />)
    expect(useLiveConnectorStatus).toHaveBeenLastCalledWith(12)
    expect(screen.getByText('status')).toBeInTheDocument()
})
it('does not start a legacy status request for a Core operation', () => {
    render(<CoreWorkflow.Provider value={{} as CoreSession}><ConnectorMethodNodeContent id="a" data={data} suppressTooltip={false} /></CoreWorkflow.Provider>)
    expect(useLiveConnectorStatus).toHaveBeenLastCalledWith(undefined)
    expect(screen.queryByText('status')).not.toBeInTheDocument()
})
