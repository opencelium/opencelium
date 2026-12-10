import { describe, expect, it } from 'vitest'
import {
    collectGlobalNames,
    buildGlobalReference,
    findGlobalReferences,
    GLOBAL_REFERENCE_TOKEN,
    globalPathIterators,
    isGlobalPath,
    isGlobalReference,
    normalizeGlobalPath,
    parseGlobalReference,
} from './globalReference'

describe('globalReference', () => {
    it('finds plain and path references with their positions', () => {
        const text = '{{global.idoitUrl}}/api?t={{global.tenants[0].id}}&m={{global.limits.maxPerPage}}'
        expect(findGlobalReferences(text)).toEqual([
            { raw: '{{global.idoitUrl}}', name: 'idoitUrl', path: '', start: 0, end: 19 },
            { raw: '{{global.tenants[0].id}}', name: 'tenants', path: '[0].id', start: 26, end: 50 },
            { raw: '{{global.limits.maxPerPage}}', name: 'limits', path: '.maxPerPage', start: 53, end: 81 },
        ])
    })

    it('skips escaped references', () => {
        expect(findGlobalReferences(String.raw`\{{global.x}} and {{global.y}}`).map((r) => r.name)).toEqual(['y'])
    })

    it('rejects names that break the naming rule', () => {
        expect(findGlobalReferences('{{global.1abc}} {{global._x}} {{global.}}')).toEqual([])
        expect(isGlobalReference(`{{global.${'a'.repeat(65)}}}`)).toBe(false)
        expect(isGlobalReference(`{{global.${'a'.repeat(64)}}}`)).toBe(true)
    })

    it('does not treat aggregator placeholders or request data as globals', () => {
        expect(findGlobalReferences('{{42}} {{report.count}} {tenant} {#3.tenant}')).toEqual([])
    })

    it('parses a field that holds only a reference', () => {
        expect(parseGlobalReference(' {{global.tenants[1]}} ')).toEqual({ name: 'tenants', path: '[1]' })
        expect(parseGlobalReference('x {{global.tenants}}')).toBeNull()
    })

    it('builds a reference that parses back', () => {
        const built = buildGlobalReference('tenants', '[0].id')
        expect(built).toBe('{{global.tenants[0].id}}')
        expect(parseGlobalReference(built)).toEqual({ name: 'tenants', path: '[0].id' })
    })

    it('reads the paths a run walks: the iterator of a loop and a quoted key', () => {
        expect(parseGlobalReference('{{global.devices.new[i].hostname}}'))
            .toEqual({ name: 'devices', path: '.new[i].hostname' })
        expect(parseGlobalReference("{{global.regions['eu-west'].url}}"))
            .toEqual({ name: 'regions', path: "['eu-west'].url" })
        expect(parseGlobalReference('{{global.regions["eu-west"]}}'))
            .toEqual({ name: 'regions', path: '["eu-west"]' })
        expect(parseGlobalReference('{{global.csv[k]}}')).toEqual({ name: 'csv', path: '[k]' })
    })

    it('reads the current part of a split, only as the last step', () => {
        expect(parseGlobalReference('{{global.csv[k]~}}')).toEqual({ name: 'csv', path: '[k]~' })
        expect(parseGlobalReference('{{global.lists.csv[k]~}}')).toEqual({ name: 'lists', path: '.csv[k]~' })
        expect(parseGlobalReference('{{global.csv[k]~.x}}')).toBeNull()
        expect(parseGlobalReference('{{global.csv[0]~}}')).toBeNull()
        expect(findGlobalReferences('a {{global.csv[k]~}} b').map((reference) => reference.raw))
            .toEqual(['{{global.csv[k]~}}'])
    })

    it('names the loop iterators of a path', () => {
        expect(globalPathIterators('.list[i].tags[j][0]')).toEqual([
            { name: 'i', isQuoted: false },
            { name: 'j', isQuoted: false },
        ])
        expect(globalPathIterators(`['j'].url["k"]`)).toEqual([
            { name: 'j', isQuoted: true },
            { name: 'k', isQuoted: true },
        ])
        expect(globalPathIterators('.csv[k]~')).toEqual([{ name: 'k', isQuoted: false }])
        expect(globalPathIterators("['eu-west'][12].x")).toEqual([])
    })

    it('rejects a path that is no path', () => {
        expect(parseGlobalReference('{{global.devices.new[ii]}}')).toBeNull()
        expect(parseGlobalReference('{{global.devices.new[}}')).toBeNull()
        expect(parseGlobalReference("{{global.devices['unclosed}}")).toBeNull()
    })

    it('tells a walkable path from a half-typed one', () => {
        expect(isGlobalPath('')).toBe(true)
        expect(isGlobalPath('.new_devices[i].hostname')).toBe(true)
        expect(isGlobalPath('.new_devices[')).toBe(false)
        expect(isGlobalPath('new_devices')).toBe(false)
    })

    it('brings what a user typed into the shape of a path', () => {
        expect(normalizeGlobalPath(' new_devices[0] ')).toBe('.new_devices[0]')
        expect(normalizeGlobalPath('.new_devices')).toBe('.new_devices')
        expect(normalizeGlobalPath('[i].hostname')).toBe('[i].hostname')
        expect(normalizeGlobalPath('{{global.devices.new[i]}}')).toBe('.new[i]')
        expect(normalizeGlobalPath('   ')).toBe('')
    })

    it('exposes a non-capturing token for split patterns', () => {
        const parts = 'a{{global.x}}b'.split(new RegExp(`(${GLOBAL_REFERENCE_TOKEN})`))
        expect(parts).toEqual(['a', '{{global.x}}', 'b'])
    })

    it('collects referenced names from nested data, once each and lower-cased', () => {
        const circular: Record<string, unknown> = {}
        circular.self = circular
        const nodes = [
            { data: { url: '/api?since={{global.lastSync}}', body: { a: '{{global.Tenants[0].id}}', b: String.raw`\{{global.escaped}}` } } },
            { data: { header: '{{global.lastsync}}', onClick: () => '{{global.fromFunction}}' } },
        ]
        expect(collectGlobalNames([nodes, circular, '{{global.extra}}'])).toEqual(['extra', 'lastsync', 'tenants'])
    })
})
