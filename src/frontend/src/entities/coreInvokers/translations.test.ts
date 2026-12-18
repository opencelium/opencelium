import { describe, expect, it } from 'vitest'
import en from '@shared/i18n/locales/en/auth.json'
import de from '@shared/i18n/locales/de/auth.json'
const codes = ['invoker-not-found', 'operation-not-found', 'access-denied', 'revision-mismatch', 'revision-required', 'invalid-invoker', 'invalid-change-body', 'operation-id-mismatch', 'invoker-name-in-use', 'invoker-name-conflict', 'invoker-file-count', 'upload-file-mix', 'zip-unreadable', 'upload-too-large', 'upload-failed', 'invoker-too-large', 'unsupported-media-type', 'invalid-download-request', 'no-invokers', 'invalid-delete-request', 'invalid-access-request', 'unknown-user', 'ambiguous-user', 'owner-access-entry', 'icon-not-found', 'icon-too-large', 'unsupported-icon', 'icons-busy', 'check-failed', 'change-failed', 'download-failed'] as const
describe('Invoker translations', () => {
    it.each([{ lang: 'en', texts: en.invokers }, { lang: 'de', texts: de.invokers }])('provides messages for every API error in $lang', ({ texts }) => {
        for (const code of codes) { expect(texts.errors[code].length).toBeGreaterThan(10); expect(texts.errors[code]).not.toBe(code) }
        expect(Object.keys(texts.levels).sort()).toEqual(['admin', 'delete', 'edit', 'none', 'view'])
    })
    it('has matching English and German UI keys', () => { expect(Object.keys(en.invokers).sort()).toEqual(Object.keys(de.invokers).sort()) })
})
