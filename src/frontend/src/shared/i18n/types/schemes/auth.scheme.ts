export interface AuthSchema {
    auth: {
        profileTotp: {
            retry: string
            profile: string
            title: string
            on: string
            off: string
            enable: string
            disable: string
            confirm: string
            cancel: string
            done: string
            scan: string
            manualSecret: string
            code: string
            disableCode: string
            password: string
            recoveryTitle: string
            recoveryWarning: string
            copy: string
            download: string
            saved: string
            errors: {
                'totp-not-available': string
                'totp-on': string
                'totp-off': string
                'no-totp-setup': string
                'invalid-totp-code': string
                'invalid-credentials': string
                'totp-blocked': string
                'session-ended': string
                'sixDigits': string
                'required': string
                'invalidCodeFormat': string
                'failed': string
                'loadFailed': string
                'copyFailed': string
                'downloadFailed': string
            }
        }
        coreTotp: {
            title: string
            codeLabel: string
            recoveryLabel: string
            useRecovery: string
            useAuthenticator: string
            errors: {
                sixDigits: string
                requiredRecovery: string
                'invalid-totp-code': string
                ended: string
                'totp-blocked': string
                'user-locked': string
                'totp-not-available': string
                sessionLoadFailed: string
                failed: string
            }
        }
        core: { remember: string; provider: string; back: string }
        fields: {
            email: {
                label: string
                placeholder: string
                required: string
                invalid: string
            }
            emailOrUsername: {
                label: string
                placeholder: string
                required: string
            }
            password: {
                label: string
                placeholder: string
                required: string
            }
        }
        actions: {
            signIn: string
            signingIn: string
            forgotPassword: string
        }
        errors: {
            failed: string
            invalidCredentials: string
            network: string
            sessionLoadFailed: string
        }
        forgotPassword: {
            notAvailable: string
            title: string
            description: string
            noEmailHint: string
            submit: string
            backToLogin: string
            success: string
        }
        setPassword: {
            title: string
            description: string
            submit: string
            backToLogin: string
            success: {
                message: string
                redirect: string
            }
            invalidLink: {
                title: string
                message: string
                requestNew: string
            }
            fields: {
                password: {
                    label: string
                    placeholder: string
                    required: string
                    minLength: string
                    maxLength: string
                    upper: string
                    lower: string
                    number: string
                    special: string
                }
                repeatPassword: {
                    label: string
                    placeholder: string
                    required: string
                    mismatch: string
                }
            }
        }
        passwordVisibility: {
            show: string
            hide: string
        }
        totp: {
            title: string
            hint: string
            verifyHint: string
            or: string
            qrAlt: string
            codeLabel: string
            codePlaceholder: string
            submit: string
            errors: {
                required: string
                invalidCode: string
            }
        }
    }
}
