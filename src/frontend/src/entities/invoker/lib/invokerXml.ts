// Writes an invoker in the XML shape the backend's InvokerParserImp reads. Element names and
// nesting matter: an element the parser does not look for is dropped without an error.

type RequiredDataItem = { name: string; visibility: string; value?: string }

function escapeXml(value: string): string {
    return String(value ?? '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
}

function parseJsonSafe(raw: unknown): unknown {
    if (raw && typeof raw === 'object') return raw
    try {
        return JSON.parse(String(raw ?? '{}'))
    } catch {
        return {}
    }
}

const isPlainObject = (value: unknown): value is Record<string, unknown> =>
    !!value && typeof value === 'object' && !Array.isArray(value)

/**
 * One body field. The parser keeps object children as a map, the children of an array as its
 * single element (an invoker describes the shape of an element, not a list of them), the text of
 * an array as comma-separated strings, and the text of anything else as its value ("null" for null).
 */
function fieldXml(name: string, value: unknown, indent: string): string {
    const open = (type: string) => `${indent}<field name="${escapeXml(name)}" type="${type}"`
    if (Array.isArray(value)) {
        if (value.length === 0) return `${open('array')}/>`
        const [first] = value
        if (isPlainObject(first)) return `${open('array')}>\n${fieldsXml(first, `${indent}    `)}${indent}</field>`
        return `${open('array')}>${escapeXml(value.map(String).join(','))}</field>`
    }
    if (isPlainObject(value)) {
        // the line break keeps a text node inside, so an empty object reads back as {} and not ""
        return `${open('object')}>\n${fieldsXml(value, `${indent}    `)}${indent}</field>`
    }
    const type = typeof value === 'number' || typeof value === 'boolean' ? typeof value : 'string'
    const text = value === null ? 'null' : value === undefined ? '' : String(value)
    return text ? `${open(type)}>${escapeXml(text)}</field>` : `${open(type)}/>`
}

function fieldsXml(fields: Record<string, unknown>, indent: string): string {
    return Object.entries(fields).map(([name, value]) => `${fieldXml(name, value, indent)}\n`).join('')
}

function buildBodySection(section: Record<string, unknown>, indent: string): string {
    const data = escapeXml(String(section.data ?? 'raw'))
    const format = escapeXml(String(section.format ?? 'json'))
    const type = escapeXml(String(section.type ?? 'object'))
    const open = `<body data="${data}" format="${format}" type="${type}">`
    if (format === 'xml') return `${open}${String(section.bodyJson ?? '').trim()}</body>`
    const parsed = parseJsonSafe(section.bodyJson)
    // The backend describes an array body by the fields of one element.
    const body = Array.isArray(parsed) ? parsed[0] : parsed
    const content = isPlainObject(body) ? fieldsXml(body, `${indent}    `) : ''
    return content ? `${open}\n${content}${indent}</body>` : `${open}</body>`
}

/** `<header><item name="…">value</item></header>`: the parser reads no other header shape. */
function buildHeaderSection(headersJson: unknown, indent: string): string {
    const headers = parseJsonSafe(headersJson)
    const entries = isPlainObject(headers) ? Object.entries(headers) : []
    if (entries.length === 0) return '<header/>'
    const items = entries
        .map(([name, value]) => `${indent}    <item name="${escapeXml(name)}" type="string">${escapeXml(String(value ?? ''))}</item>`)
        .join('\n')
    return `<header>\n${items}\n${indent}</header>`
}

function buildRequiredDataItem(item: RequiredDataItem): string {
    const open = `        <item name="${escapeXml(item.name)}" type="string" visibility="${escapeXml(item.visibility)}"`
    return item.value ? `${open}>${escapeXml(item.value)}</item>` : `${open}/>`
}

export function buildInvokerXml(data: Record<string, unknown>): string {
    const requiredData = (data.requiredData as RequiredDataItem[]) ?? []
    const operations = (data.operations as Record<string, unknown>[]) ?? []

    const operationsXml = operations
        .map((op) => {
            // the parser reads `type` off every operation and fails without it, so it is always written
            const type = op.testConnection ? 'test' : ''
            const req = (op.request ?? {}) as Record<string, unknown>
            const res = (op.response ?? {}) as Record<string, unknown>
            const success = (res.success ?? {}) as Record<string, unknown>
            const fail = (res.fail ?? {}) as Record<string, unknown>

            return `        <operation name="${escapeXml(String(op.name ?? ''))}" type="${type}">
            <request>
                <method>${escapeXml(String(op.method ?? 'GET'))}</method>
                <endpoint>${escapeXml(String(op.endpoint ?? ''))}</endpoint>
                ${buildHeaderSection(req.headersJson, '                ')}
                ${buildBodySection(req, '                ')}
            </request>
            <response>
                <success status="${escapeXml(String(success.status ?? '200'))}">
                    ${buildHeaderSection(success.headersJson, '                    ')}
                    ${buildBodySection(success, '                    ')}
                </success>
                <fail status="${escapeXml(String(fail.status ?? '400'))}">
                    ${buildHeaderSection(fail.headersJson, '                    ')}
                    ${buildBodySection(fail, '                    ')}
                </fail>
            </response>
        </operation>`
        })
        .join('\n')

    return `<invoker type="RESTful">
    <name>${escapeXml(String(data.name ?? ''))}</name>
    <description>${escapeXml(String(data.description ?? ''))}</description>
    <hint>${escapeXml(String(data.hint ?? ''))}</hint>
    <icon/>
    <requiredData>
${requiredData.map(buildRequiredDataItem).join('\n')}
    </requiredData>
    <authType>${escapeXml(String(data.authType ?? ''))}</authType>
    <operations>
${operationsXml}
    </operations>
</invoker>`
}
