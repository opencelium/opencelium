import { Outlet, Link, useMatch, useNavigate } from 'react-router-dom'
import { Button, Dropdown, Layout, Space, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useAuth } from '../useAuth'
import { CommandPalette } from '@widgets/CommandPalette/CommandPalette'
import { useTheme } from '@shared/theme/hooks/useTheme'
import { LanguageToggle } from '@features/user/language/LanguageToggle'
import { GlobalModal } from '@app/layouts/AppLayout/GlobalModal/GlobalModal'
export default function CoreLayout() {
    const navigate = useNavigate()
    const { user, normalizedUser, logout } = useAuth()
    const { t } = useTranslation('auth')
    const { themeMode, toggleTheme } = useTheme()
    const create = useMatch('/workflow/create')
    const update = useMatch('/workflow/update/:connectionId')
    const editing = create || update
    if (editing) return <div style={{ height: '100dvh' }}><Outlet /><GlobalModal /></div>
    return <Layout style={{ minHeight: '100vh' }}>
        <Space style={{ padding: 24, justifyContent: 'space-between', width: '100%' }}>
            <Typography.Title level={4}>OpenCelium</Typography.Title>
            <Link data-testid="core-connectors-link" to="/connectors">{t('connectors.title')}</Link>
            <Link to="/workflow">{t('wf.title')}</Link>
            <Link data-testid="core-variables-link" to="/global-variables">{t('variables.title')}</Link>
            <Link data-testid="core-invokers-link" to="/invokers">{t('invokers.title')}</Link>
            {normalizedUser?.roles.includes('ADMIN') && <><Link data-testid="core-settings-link" to="/settings">{t('settings.title')}</Link><CommandPalette /></>}
            <Space>
                <LanguageToggle testId="core-language" />
                <Button data-testid="core-theme" onClick={toggleTheme}>{t(themeMode === 'dark' ? 'settings.lightTheme' : 'settings.darkTheme')}</Button>
                <Dropdown menu={{ items: [
                    { key: 'profile', label: t('profileTotp.profile'), onClick: () => navigate('/profile') },
                    { key: 'logout', label: t('settings.logout'), onClick: () => void logout() },
                ] }}>
                    <Button data-testid="core-user-menu">{user?.username}</Button>
                </Dropdown>
            </Space>
        </Space>
        <Layout.Content style={{ padding: 24 }}><Outlet /></Layout.Content>
        <GlobalModal />
    </Layout>
}
