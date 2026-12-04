import type { EntityDefinition } from '@/engine/entity/EntityDefinition'
import CoreSettingsPage from './CoreSettingsPage'
export const coreSettingsDefinition: EntityDefinition = {
    name: 'coreSettings', fields: [], sections: [], wizard: { image: '', steps: [] },
    routes: [{ type: 'view', path: '/settings', element: <CoreSettingsPage /> }],
    commands: () => [{ type: 'literal', value: 'settings', group: 'navigate', icon: 'settings',
        description: 'commandPalette.descriptions.coreSettings',
        access: { rules: [{ effect: 'allow', roles: ['ADMIN'] }] },
        execute: (_, ctx) => ctx.navigate('/settings') }],
}
