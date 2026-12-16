import { apiExecutor } from '@shared/api/apiExecutor'
import { normalizeInvokerNameForComparison } from '@entities/invoker/lib/invokerName'

const RAW_XML_URL = (name: string) => `/invoker/${encodeURIComponent(name)}/xml`

export type InvokerXmlProblem =
    | { kind: 'syntax'; reason: string; line?: number }
    | { kind: 'root' }
    | { kind: 'missingName' }
    | { kind: 'nameChanged'; original: string; edited: string }

/** The file exactly as it is stored, with icon, tags, field types and visibility that the JSON lacks. */
export async function fetchInvokerXml(name: string): Promise<string> {
    const xml: unknown = await apiExecutor({
        url: RAW_XML_URL(name),
        method: 'GET',
        options: { responseType: 'arraybuffer', headers: { Accept: 'application/xml' } },
    })
    if (typeof xml !== 'string' || !xml.trim()) throw new Error(`Invoker ${name} has no XML`)
    return xml
}

// Firefox puts the reason in <parsererror> itself, Chrome nests it in a <div>; both say "line N".
const readSyntaxProblem = (document: Document): InvokerXmlProblem | null => {
    const error = document.getElementsByTagName('parsererror')[0]
    if (!error) return null
    const text = (error.textContent ?? '').replace(/\s+/g, ' ').trim()
    const line = Number(/line (?:number )?(\d+)/i.exec(text)?.[1])
    const reason = /error on line \d+ at column \d+: (.*?)(?: Below is| $|$)/i.exec(text)?.[1] ?? text
    return { kind: 'syntax', reason, ...(Number.isFinite(line) && line > 0 ? { line } : {}) }
}

const sameInvokerName = (a: string, b: string) =>
    normalizeInvokerNameForComparison(a.replace(/\s+/g, ' ')) === normalizeInvokerNameForComparison(b.replace(/\s+/g, ' '))

/**
 * Checks what the backend would refuse or misread before the file is replaced. A changed
 * `<name>` is refused: the backend would store it as a second invoker next to this one.
 */
export function checkInvokerXml(xml: string, originalName: string): InvokerXmlProblem | null {
    const document = new DOMParser().parseFromString(xml, 'application/xml')
    const syntax = readSyntaxProblem(document)
    if (syntax) return syntax
    const root = document.documentElement
    if (root.nodeName !== 'invoker') return { kind: 'root' }
    const nameNode = Array.from(root.children).find((child) => child.nodeName === 'name')
    const edited = nameNode?.textContent?.trim() ?? ''
    if (!edited) return { kind: 'missingName' }
    if (!sameInvokerName(edited, originalName)) return { kind: 'nameChanged', original: originalName, edited }
    return null
}
