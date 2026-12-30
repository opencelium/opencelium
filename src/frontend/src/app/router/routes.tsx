import {lazy} from 'react'
import type { JSX } from 'react'
import { Navigate } from 'react-router-dom'
import { AuthGuard } from './guards/AuthGuard'
import {AppLayout} from "@app/layouts/AppLayout/AppLayout.tsx";
import {PublicLayout} from "@app/layouts/PublicLayout.tsx";
import {Sandbox} from "@features/sandbox/ui/Sandbox.tsx";
import {WorkflowRouteGuard} from "@features/workflow/WorkflowRouteGuard.tsx";
import {RequireComponentRead} from "@app/router/guards/RequireComponentRead.tsx";
import {buildEntityRoutes} from "@app/router/buildEntityRoutes.tsx";
import ResettableRoute from "@app/router/wrappers/ResettableRoute.tsx";
import CheckLdapPage from "@pages/LdapPage/CheckLdapPage.tsx";
import UIPage from "@pages/UIPage/UIPage.tsx";
import {ResetPasswordRedirect} from "@pages/SetPasswordPage/ResetPasswordRedirect.tsx";

const LoginPage = lazy(() => import('@pages/LoginPage'))
const ForgotPasswordPage = lazy(() => import('@pages/ForgotPasswordPage'))
const SetPasswordPage = lazy(() => import('@pages/SetPasswordPage'))
const ProfilePage = lazy(() => import('@pages/ProfilePage/ProfilePage.tsx'))
const DashboardPage = lazy(() => import('@pages/DashboardPage'))
const NotFoundPage = lazy(() => import('@pages/NotFoundPage'))

type RouteConfig = {
    element: JSX.Element
    path?: string
    children?: RouteConfig[]
}

import { runtimeConfig } from '@shared/config/runtimeConfig'
import CoreProfilePage from '@features/auth/core/profile/CoreProfilePage'
import CoreLayout from '@features/auth/core/CoreLayout'
import OidcCallback from '@features/auth/core/Oidc'
import CoreSettingsPage from '@entities/coreSettings/CoreSettingsPage'
const Workflows = lazy(() => import('@entities/coreWorkflows/Workflows'))
const WorkflowEditor = lazy(() => import('@entities/coreWorkflows/Editor'))
const CoreVariablesPage = lazy(() => import('@entities/coreVariables/CoreVariablesPage'))
const CoreConnectorsPage = lazy(() => import('@entities/coreConnectors/CoreConnectorsPage'))
const CoreConnectorDetailPage = lazy(() => import('@entities/coreConnectors/CoreConnectorDetailPage'))
const CoreInvokersPage = lazy(() => import('@entities/coreInvokers/CoreInvokersPage'))
const CoreInvokerDetailPage = lazy(() => import('@entities/coreInvokers/CoreInvokerDetailPage'))

export function getRoutes(): RouteConfig[] {
    if (runtimeConfig.authBackend === 'core') return [
        { element: <PublicLayout/>, children: [
            { path: '/login', element: <LoginPage/> },
            { path: '/login/oidc', element: <OidcCallback/> },
        ] },
        { element: <AuthGuard/>, children: [{ element: <CoreLayout/>, children: [
            { path: '/', element: <CoreSettingsPage/> },
            { path: '/settings', element: <CoreSettingsPage/> },
            { path: '/profile', element: <CoreProfilePage/> },
            { path: '/workflow', element: <Workflows/> },
            { path: '/workflow/create', element: <WorkflowEditor/> },
            { path: '/workflow/update/:connectionId', element: <WorkflowEditor/> },
            { path: '/global-variables', element: <CoreVariablesPage/> },
            { path: '/connectors', element: <CoreConnectorsPage/> },
            { path: '/connectors/:key', element: <CoreConnectorDetailPage/> },
            { path: '/invokers', element: <CoreInvokersPage/> },
            { path: '/invokers/:key', element: <CoreInvokerDetailPage/> },
            { path: '*', element: <NotFoundPage/> },
        ] }] },
    ]
    const {appRoutes} = buildEntityRoutes();
    return [
        {
            element: <PublicLayout/>,
            children: [
                {path: '/login', element: <LoginPage/>},
                {path: '/forgot-password', element: <ForgotPasswordPage/>},
                {path: '/set-password', element: <SetPasswordPage/>},
                {path: '/reset-password', element: <ResetPasswordRedirect/>},
            ],
        },
        {
            element: <AuthGuard/>,
            children: [{
                element: <AppLayout/>,
                children: [
                    {path: '/sandbox', element: <Sandbox/>},
                    ...appRoutes,
                    // Old URL — kept so bookmarks/links from before the update-assistant path was hyphenated still work.
                    {path: '/update_assistant', element: <Navigate to="/update-assistant" replace/>},
                    {path: '/ldap/check', element: <CheckLdapPage/>},
                    {
                        path: '/ui/config',
                        element: <ResettableRoute><UIPage/></ResettableRoute>
                    },
                ],
            }],
        },
        {
            element: <AuthGuard/>,
            children: [{
                element: <AppLayout isNotCard/>,
                children: [
                    {path: '/', element: <RequireComponentRead component="DASHBOARD"><DashboardPage/></RequireComponentRead>},
                    {path: '/profile', element: <RequireComponentRead component="MYPROFILE"><ProfilePage/></RequireComponentRead>},
                    {path: '*', element: <NotFoundPage/>},
                ],
            }],
        },
        {
            element: <AuthGuard/>,
            children: [{
                element: <AppLayout isNotCard hasNoHeader hasNoFooter/>,
                children: [
                    {
                        path: '/workflow/create',
                        element: <ResettableRoute><WorkflowRouteGuard mode="create"/></ResettableRoute>
                    },
                    {
                        path: '/workflow/update/:connectionId',
                        element: <ResettableRoute><WorkflowRouteGuard mode="update"/></ResettableRoute>
                    },
                ],
            }],
        },
    ]
}
