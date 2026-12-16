// The wizard writes an invoker from its form, which models only part of the file. Saving that
// alone drops paging (operation type="page", <pagination>), the icon, category tags and anything
// else the form does not know, so an unchanged save would change how a workflow runs.

const INVOKER_PARTS_OF_WIZARD = new Set(['name', 'description', 'hint', 'requiredData', 'authType', 'operations'])
const OPERATION_PARTS_OF_WIZARD = new Set(['request', 'response'])
/** Operation types the wizard sets itself: its "test connection" switch writes one or the other. */
const WIZARD_OPERATION_TYPES = new Set(['test', ''])

const parse = (xml: string): Element | null => {
    const document = new DOMParser().parseFromString(xml, 'application/xml')
    if (document.getElementsByTagName('parsererror').length > 0) return null
    return document.documentElement.nodeName === 'invoker' ? document.documentElement : null
}

const childElements = (node: Element, name?: string) =>
    Array.from(node.children).filter((child) => name === undefined || child.nodeName === name)

const operationsOf = (invoker: Element) =>
    childElements(invoker, 'operations').flatMap((operations) => childElements(operations, 'operation'))

function copyMissingAttributes(from: Element, to: Element) {
    for (const { name, value } of Array.from(from.attributes)) {
        if (!to.hasAttribute(name)) to.setAttribute(name, value)
    }
}

/** Puts the stored children the wizard does not own back, ahead of the wizard's own ones. */
function keepStoredChildren(stored: Element, built: Element, ownedByWizard: Set<string>) {
    const anchor = built.firstElementChild
    for (const child of childElements(stored)) {
        if (ownedByWizard.has(child.nodeName)) continue
        childElements(built, child.nodeName).forEach((element) => element.remove())
        built.insertBefore(built.ownerDocument.importNode(child, true), anchor)
    }
}

function keepStoredOperationParts(stored: Element, built: Element) {
    const storedType = stored.getAttribute('type') ?? ''
    if (!WIZARD_OPERATION_TYPES.has(storedType) && built.getAttribute('type') !== 'test') {
        built.setAttribute('type', storedType)
    }
    copyMissingAttributes(stored, built)
    keepStoredChildren(stored, built, OPERATION_PARTS_OF_WIZARD)
}

/**
 * The wizard's XML with what it does not edit taken from the stored file: root attributes,
 * the icon, invoker and operation pagination, a paged operation's type, and any other element
 * outside the wizard's fields. Operations are matched by name; a renamed one starts fresh.
 * Returns the wizard's XML unchanged when the stored file cannot be read.
 */
export function keepStoredInvokerParts(builtXml: string, storedXml: string): string {
    const built = parse(builtXml)
    const stored = parse(storedXml)
    if (!built || !stored) return builtXml

    copyMissingAttributes(stored, built)
    keepStoredChildren(stored, built, INVOKER_PARTS_OF_WIZARD)

    const storedOperations = new Map(operationsOf(stored).map((operation) => [operation.getAttribute('name'), operation]))
    for (const operation of operationsOf(built)) {
        const match = storedOperations.get(operation.getAttribute('name'))
        if (match) keepStoredOperationParts(match, operation)
    }

    return new XMLSerializer().serializeToString(built.ownerDocument)
}
