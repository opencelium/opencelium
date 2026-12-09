export type GlobalReference = {
    raw: string
    name: string
    path: string
    start: number
    end: number
}

const NAME = String.raw`[A-Za-z][A-Za-z0-9_]{0,63}`
// A step of a path, as the backend reads it: a field, an index, the iterator of a loop (a single
// letter, quoted or not) or a quoted key. `{{global.tenants[i].regions['eu-west'].url}}`.
const STEP = String.raw`\.[A-Za-z0-9_-]+|\[\d+\]|\[[A-Za-z]\]|\['[^'\]{}]*'\]|\["[^"\]{}]*"\]`
// The current part of a SplitString loop, `{{global.csv[k]~}}`: only ever the last step.
const SPLIT_PART = String.raw`\[[A-Za-z]\]~`
const PATH = String.raw`(?:${STEP})*(?:${SPLIT_PART})?`

// Non-capturing on purpose: callers splice it into their own alternations and `split()` patterns.
// A leading backslash escapes the token (`\{{global.x}}` is literal text), as on the backend.
export const GLOBAL_REFERENCE_TOKEN = String.raw`(?<!\\)\{\{global\.${NAME}${PATH}\}\}`

const PARSE_RE = new RegExp(String.raw`(?<!\\)\{\{global\.(${NAME})(${PATH})\}\}`, 'g')
const WHOLE_RE = new RegExp(String.raw`^\{\{global\.(${NAME})(${PATH})\}\}$`)

export function findGlobalReferences(text: string): GlobalReference[] {
    return Array.from(text.matchAll(PARSE_RE), (match) => ({
        raw: match[0],
        name: match[1],
        path: match[2],
        start: match.index,
        end: match.index + match[0].length,
    }))
}

export function parseGlobalReference(text: string): Pick<GlobalReference, 'name' | 'path'> | null {
    const match = WHOLE_RE.exec(text.trim())
    return match ? { name: match[1], path: match[2] } : null
}

export const isGlobalReference = (text: string): boolean => parseGlobalReference(text) !== null

export const buildGlobalReference = (name: string, path = ''): string => `{{global.${name}${path}}}`

const PATH_RE = new RegExp(String.raw`^${PATH}$`)

/** Tells whether `path` is a path the backend can walk; the empty path, the whole value, is one. */
export const isGlobalPath = (path: string): boolean => PATH_RE.test(path)

export type GlobalPathIterator = { name: string; isQuoted: boolean }

const ITERATOR_RE = /\[(?:'([A-Za-z])'|"([A-Za-z])"|([A-Za-z]))\]/g

/**
 * The loop iterators a path names: `[i]`, `[k]~`, and a quoted single letter `['j']`, which the
 * backend puts in place of a running loop's key and otherwise reads as a key of that name.
 */
export const globalPathIterators = (path: string): GlobalPathIterator[] =>
    Array.from(path.matchAll(ITERATOR_RE), ([, single, double, bare]) => ({
        name: bare ?? single ?? double,
        isQuoted: bare === undefined,
    }))

/**
 * The iterators the path of `reference` names that none of `iterators`, the loops around it, has:
 * a run cannot fill them in. A quoted single letter is a key when no loop runs, so it never counts.
 */
export const getStrayIterators = (reference: string | undefined, iterators: readonly string[]): string[] => {
    const parsed = reference ? parseGlobalReference(reference) : null
    if (!parsed) return []
    return globalPathIterators(parsed.path)
        .filter((iterator) => !iterator.isQuoted && !iterators.includes(iterator.name))
        .map((iterator) => iterator.name)
}

/**
 * Brings what a user typed into the shape of a path: `new_devices[0]` becomes `.new_devices[0]`,
 * a pasted whole reference keeps only its path. The result is not necessarily valid - an input
 * that is still half-typed stays as it is, so {@link isGlobalPath} has the last word.
 */
export function normalizeGlobalPath(input: string): string {
    const text = input.trim()
    if (!text) return ''
    const pasted = parseGlobalReference(text)
    if (pasted) return pasted.path
    return text.startsWith('.') || text.startsWith('[') ? text : `.${text}`
}

// Names referenced anywhere inside arbitrary data (graph nodes, field bindings). Lower-cased,
// because names are unique whatever their case on the backend.
export function collectGlobalNames(values: unknown[]): string[] {
    const names = new Set<string>()
    values.forEach((value) => {
        let text: string | undefined
        try {
            text = typeof value === 'string' ? value : JSON.stringify(value)
        } catch {
            return
        }
        if (text) findGlobalReferences(text).forEach((reference) => names.add(reference.name.toLowerCase()))
    })
    return [...names].sort()
}
