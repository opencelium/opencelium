import { parse, type Fields, type Variable } from './api'

export function display(item: Variable) {
    if (item.secret) return '****'
    if (item.value === undefined) return '…'
    return typeof item.value === 'string' ? item.value : JSON.stringify(item.value)
}
export function draft(item?: Variable) {
    return {
        name: item?.name ?? '',
        description: item?.description ?? '',
        workflows: item?.workflows ?? [],
        secret: item?.secret ?? false,
        addresses: item?.addresses ?? [],
        json: !!item && !item.secret && typeof item.value !== 'string',
        alternateValue: '',
        value: item && !item.secret ? display(item) : '',
    }
}
export type Draft = ReturnType<typeof draft>
export function toggleSecret(data: Draft) {
    return { secret: !data.secret, value: data.alternateValue, alternateValue: data.value }
}

function validAddress(address: string) {
    if (!/^https?:\/\/[^\s/?#@\\]+$/i.test(address) || address.endsWith(':')) return false
    try {
        return !!new URL(address).hostname
    } catch {
        return false
    }
}
export function prepare(d: Draft, item?: Variable) {
    if (!/^[a-zA-Z][a-zA-Z0-9_-]{0,99}$/.test(d.name)) return 'invalidName'
    if (d.workflows.length > 100) return 'limit'
    const fields: Partial<Fields> = {
        name: d.name,
        description: d.description || null,
        workflows: d.workflows.length ? d.workflows : null,
        secret: d.secret,
    }
    if (d.secret) {
        if (!d.addresses.length || d.addresses.length > 20 || !d.addresses.every(validAddress)) return 'invalidAddresses'
        fields.addresses = d.addresses
        if (d.value === '****' || (!d.value && (!item?.secret || d.addresses.some((a) => !item.addresses?.includes(a)))))
            return 'needValue'
        if (d.value) fields.value = d.value
    } else {
        if (item?.secret && !d.value) return 'needValue'
        try {
            fields.value = d.json ? parse(d.value) : d.value
        } catch {
            return 'invalidJson'
        }
    }
    if (item) {
        for (const field of Object.keys(fields) as (keyof Fields)[]) {
            if (field === 'value' && item.secret !== d.secret) continue
            if (JSON.stringify(fields[field]) === JSON.stringify(item[field])) delete fields[field]
        }
    }
    if (item && fields.value === '****') return 'needValue'
    return fields
}
