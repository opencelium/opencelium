import { describe, expect, it } from 'vitest'
import { normalizeLanguage } from './languages'

describe('normalizeLanguage', () => {
    it('accepts the codes the app itself writes', () => {
        expect(normalizeLanguage('en')).toBe('en')
        expect(normalizeLanguage('de')).toBe('de')
        expect(normalizeLanguage('es')).toBe('es')
        expect(normalizeLanguage('fr')).toBe('fr')
        expect(normalizeLanguage('it')).toBe('it')
    })

    it('accepts the spellings older accounts hold', () => {
        expect(normalizeLanguage('eng')).toBe('en')
        expect(normalizeLanguage('deu')).toBe('de')
        expect(normalizeLanguage('ger')).toBe('de')
        expect(normalizeLanguage('EN')).toBe('en')
        expect(normalizeLanguage(' de ')).toBe('de')
        expect(normalizeLanguage('de-DE')).toBe('de')
        expect(normalizeLanguage('en_US')).toBe('en')
        expect(normalizeLanguage('spa')).toBe('es')
        expect(normalizeLanguage('es-ES')).toBe('es')
        expect(normalizeLanguage('fra')).toBe('fr')
        expect(normalizeLanguage('fre')).toBe('fr')
        expect(normalizeLanguage('fr_CA')).toBe('fr')
        expect(normalizeLanguage('ita')).toBe('it')
    })

    it('rejects anything without a bundled locale', () => {
        expect(normalizeLanguage('pt')).toBeNull()
        expect(normalizeLanguage('sp')).toBeNull()
        expect(normalizeLanguage('')).toBeNull()
        expect(normalizeLanguage('deutsch')).toBeNull()
        expect(normalizeLanguage(null)).toBeNull()
        expect(normalizeLanguage(undefined)).toBeNull()
        expect(normalizeLanguage(2)).toBeNull()
    })
})
