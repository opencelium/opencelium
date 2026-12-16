import { describe, expect, it } from 'vitest'
import { isUnlimitedOperations } from '@entities/subscription/model/operationLimit'
import { resolveSubscriptionIssue } from '@entities/subscription/model/useSubscriptionIssue'
import type { ActiveSubscription } from '@entities/subscription/model/types'

const sub = (overrides: Partial<ActiveSubscription>): ActiveSubscription => ({
    subId: 's1',
    licenseId: 'l1',
    type: 'ENTERPRISE',
    startDate: 0,
    endDate: 0,
    duration: '',
    totalOperationUsage: 25_000,
    currentOperationUsage: 0,
    active: true,
    monthPeriod: { startDate: 0, endDate: 0 },
    extraOps: null,
    ...overrides,
})

describe('isUnlimitedOperations', () => {
    it('treats 0 as unlimited', () => {
        expect(isUnlimitedOperations(0)).toBe(true)
    })

    it('treats a positive limit, or no value yet, as limited', () => {
        expect(isUnlimitedOperations(25_000)).toBe(false)
        expect(isUnlimitedOperations(undefined)).toBe(false)
        expect(isUnlimitedOperations(null)).toBe(false)
    })
})

describe('resolveSubscriptionIssue with operation limits', () => {
    it('never reports opsLimit for an unlimited license', () => {
        expect(resolveSubscriptionIssue(sub({ totalOperationUsage: 0, currentOperationUsage: 1_000_000 }))).toBeNull()
    })

    it('reports opsLimit once a limited license is used up', () => {
        expect(resolveSubscriptionIssue(sub({ totalOperationUsage: 100, currentOperationUsage: 100 }))).toBe('opsLimit')
    })
})
