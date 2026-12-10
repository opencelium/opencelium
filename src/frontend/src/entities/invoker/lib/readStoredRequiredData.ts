import type { InvokerRequiredDataItem, InvokerRequiredDataVisibility } from '@entities/invoker/model/types'

const VISIBILITIES: readonly InvokerRequiredDataVisibility[] = ['public', 'protected', 'private']

const toVisibility = (value: string | null): InvokerRequiredDataVisibility =>
    VISIBILITIES.find((visibility) => visibility === value) ?? 'public'

/** The `<requiredData>` items of a stored invoker file, with visibility and value. */
export function readStoredRequiredData(xml: string): InvokerRequiredDataItem[] {
    const document = new DOMParser().parseFromString(xml, 'application/xml')
    if (document.getElementsByTagName('parsererror').length > 0) throw new Error('Invoker XML cannot be parsed')
    const requiredData = Array.from(document.documentElement.children).find((child) => child.nodeName === 'requiredData')
    return Array.from(requiredData?.children ?? [])
        .filter((item) => item.nodeName === 'item')
        .map((item) => ({
            name: item.getAttribute('name') ?? '',
            visibility: toVisibility(item.getAttribute('visibility')),
            value: item.textContent ?? '',
        }))
}
