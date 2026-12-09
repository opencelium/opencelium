import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

describe('build-time app version', () => {
    it('is the version in package.json', () => {
        const { version } = JSON.parse(readFileSync(resolve(process.cwd(), 'package.json'), 'utf-8')) as { version: string }
        expect(__APP_VERSION__).toBe(version)
    })
})
