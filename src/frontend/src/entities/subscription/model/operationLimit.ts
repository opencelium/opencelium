/**
 * A license reports `totalOperationUsage: 0` when it has no monthly API-operation
 * cap. Show "Unlimited" for it, never a limit of 0 or a usage bar against it.
 */
export const isUnlimitedOperations = (totalOperationUsage: number | null | undefined): boolean =>
    totalOperationUsage === 0
