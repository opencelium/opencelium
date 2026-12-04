import type {ReactNode} from "react"
import {SocketTransportProvider} from "@shared/api/socket/SocketTransportProvider"
import {SessionEventsHandler} from "@features/auth/socket/SessionEventsHandler"
import {CurrentSchedulesProvider} from "@entities/schedule/socket/CurrentSchedulesProvider"
import {CurrentSubscriptionProvider} from "@entities/subscription/socket/CurrentSubscriptionProvider"
import {SupportFileEventsProvider} from "@entities/supportFile/socket/SupportFileEventsProvider"
import {ConnectorStatusSocketProvider} from "@entities/connector/socket/ConnectorStatusSocketProvider"
import {SystemMetricsProvider} from "@widgets/SystemMetrics/socket/SystemMetricsProvider"

type Props = {children: ReactNode}

import { runtimeConfig } from '@shared/config/runtimeConfig'

export function SocketProvider({children}: Props) {
    if (runtimeConfig.authBackend === 'core') return <>{children}</>
    return (
        <SocketTransportProvider>
            <SessionEventsHandler />
            <CurrentSchedulesProvider>
                <CurrentSubscriptionProvider>
                    <SupportFileEventsProvider>
                        <ConnectorStatusSocketProvider>
                            <SystemMetricsProvider>
                                {children}
                            </SystemMetricsProvider>
                        </ConnectorStatusSocketProvider>
                    </SupportFileEventsProvider>
                </CurrentSubscriptionProvider>
            </CurrentSchedulesProvider>
        </SocketTransportProvider>
    )
}
