import { describe, expect, it } from 'vitest'
import { cleanProxy, valuesDraft, valuesPatch } from './helpers'
import { can, levels } from './types'
import type { ConfigItem, Connector } from './types'
const original: Connector = { key: 'k', name: 'CRM', description: null, invoker: 'i', owner: 'owner', timeoutSeconds: 30, tlsCertificateCheck: true, proxy: { mode: 'own', url: 'http://proxy:3128', username: 'user', password: '****' }, values: { baseUrl: 'https://example.com', apiKey: '****' }, missing: [], addresses: [], session: { status: 'none', expiresAt: null }, test: { status: 'not-tested', testedAt: null, reason: null, statusCode: null, step: null, message: null } }
const items: ConfigItem[] = [{ name: 'baseUrl', access: 'public' }, { name: 'apiKey', access: 'protected' }, { name: 'session', access: 'private' }]
describe('Connector values and credentials', () => {
    it('does not copy masked secrets into a draft', () => { const draft = valuesDraft(original); expect(draft.values).toEqual({ baseUrl: 'https://example.com' }); expect(draft.proxy.password).toBeUndefined() })
    it('omits unchanged fields and stored credentials', () => { expect(valuesPatch(original, valuesDraft(original), items)).toEqual({}) })
    it('sends only changes, explicit null removals, TLS and address consent', () => {
        const draft = valuesDraft(original); draft.values.baseUrl = 'https://new.example.com'; draft.removed = ['apiKey']; draft.tls = false; draft.acceptAddresses = true
        expect(valuesPatch(original, draft, items)).toEqual({ values: { baseUrl: 'https://new.example.com', apiKey: null }, tlsCertificateCheck: false, acceptAddresses: true })
    })
    it('never sends private items or masks', () => { const draft = valuesDraft(original); draft.values = { apiKey: '****', session: 'private' }; expect(valuesPatch(original, draft, items)).toEqual({}) })
    it('sends a new protected value without discarding another stored value', () => { const draft = valuesDraft(original); draft.values.apiKey = 'new'; expect(valuesPatch(original, draft, items)).toEqual({ values: { apiKey: 'new' } }) })
    it('sends an own proxy in full without its unchanged masked password', () => { const draft = valuesDraft(original); draft.proxy.url = 'http://new-proxy:80'; expect(valuesPatch(original, draft, items)).toEqual({ proxy: { mode: 'own', url: 'http://new-proxy:80', username: 'user' } }) })
    it('includes a newly entered proxy password', () => { const draft = valuesDraft(original); draft.proxy.password = 'new'; expect(valuesPatch(original, draft, items)).toEqual({ proxy: { mode: 'own', url: 'http://proxy:3128', username: 'user', password: 'new' } }) })
    it.each(['inherit', 'none'] as const)('removes own credentials in %s mode', mode => { expect(cleanProxy({ mode, url: 'http://proxy', username: 'u', password: 'secret' })).toEqual({ mode }) })
    it.each(levels)('uses the cumulative permission matrix for %s', level => { for (const minimum of levels) expect(can(level, minimum)).toBe(levels.indexOf(level) >= levels.indexOf(minimum)) })
    it('denies actions before access is known', () => { expect(can(undefined, 'view')).toBe(false) })
})
