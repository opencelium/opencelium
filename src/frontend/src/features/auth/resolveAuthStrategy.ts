import {PasswordStrategy} from "@features/auth/strategies/PasswordStrategy.ts";
import {OAuthStrategy} from "@features/auth/strategies/OAuthStrategy.ts";
import {ApiKeyStrategy} from "@features/auth/strategies/ApiKeyStrategy.ts";

import { runtimeConfig } from '@shared/config/runtimeConfig'
import { CoreSessionStrategy } from './strategies/CoreSessionStrategy'

export type AuthMethod = 'password' | 'oauth' | 'apiKey' | 'mock'

export function resolveAuthStrategy(method: AuthMethod) {
    if (runtimeConfig.authBackend === 'core') return new CoreSessionStrategy()
    switch (method) {
        case 'password':
            return new PasswordStrategy()
        case 'oauth':
            return new OAuthStrategy()
        case 'apiKey':
            return new ApiKeyStrategy()
        default:
            throw new Error('Unknown auth method')
    }
}
