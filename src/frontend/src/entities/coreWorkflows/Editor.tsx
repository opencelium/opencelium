import { useEffect, useState, useMemo, useRef } from 'react'
import { Spin, message } from 'antd'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { useAuth } from '@features/auth/useAuth'
import Workflow from '@features/workflow'
import { ApiFetchError } from '@shared/api/apiFetch'
import { runWithoutUnsavedChangesGuard } from '@features/workflow/hooks/unsavedChangesGuard'
import { can } from '../coreConnectors/types'
import { connectorsApi } from '../coreConnectors/api'
import { variablesApi } from '../coreVariables/api'
import { invokersApi } from '../coreInvokers/api'
import type { OperationRequest, OperationBody } from '../invoker/model/types'
import { api } from './api'
import { group, type Body, type Revision, type Report } from './model'
import { Failure } from './Workflows'
import { CoreWorkflow, type Catalog, type CoreSession } from './context'
import { aliasOf, fromCore, toCore, operationHeaders } from './adapter'
const empty: Body = { name: '', description: null, draft: { nodes: {}, order: [] } }
async function catalog(): Promise<Catalog> {
    const list = (await connectorsApi.list()).filter((c) => can(c.access, 'execute'))
    const invokers = new Map<string, ReturnType<typeof invokersApi.read>>()
    for (const c of list) if (!invokers.has(c.invoker)) invokers.set(c.invoker, invokersApi.read(c.invoker))
    return Promise.all(
        list.map(async (c, i) => {
            const form = await invokers
                .get(c.invoker)!
                .then((r) => r.value)
                .catch(() => undefined)
            const operations = (form?.operations ?? []).map((op) => {
                const req = (op.request ?? {}) as Record<string, unknown>
                const body: OperationBody = { data: 'raw', fields: {}, format: 'json', type: 'object' }
                const result = { status: '200', header: {}, body }
                return {
                    name: op.id,
                    type: '',
                    request: {
                        method: String(req.method ?? 'GET') as OperationRequest['method'],
                        endpoint: String(req.url ?? ''),
                        header: operationHeaders(req.headers ?? req.header),
                        body: { ...body, fields: req.body ?? {} },
                    },
                    response: { name: op.id, success: result, fail: { ...result, status: '500' } },
                }
            })
            return {
                key: c.key,
                connectorId: i + 1,
                title: c.name,
                description: c.description ?? '',
                sslCert: true,
                timeout: 0,
                status: 'UNKNOWN',
                lastCheckedAt: null,
                lastTestError: null,
                invoker: {
                    name: c.invoker,
                    description: '',
                    authType: '',
                    hint: '',
                    icon: '',
                    hasManualSync: false,
                    requiredData: {},
                    operations,
                },
            }
        }),
    )
}
export default function Editor() {
    const { connectionId } = useParams()
    const { t } = useTranslation('auth')
    const roles = useAuth().normalizedUser?.roles ?? []
    if (!connectionId && !roles.some((r) => r === 'ADMIN' || r === 'MEMBER')) return <Link to="/workflow">← {t('wf.title')}</Link>
    return <Session key={connectionId ?? 'new'} id={connectionId} />
}
function Session({ id }: { id?: string }) {
    const { t } = useTranslation('auth'),
        navigate = useNavigate()
    const [old, load] = useState<Revision>(),
        [error, fail] = useState<unknown>(),
        [connectors, setCatalog] = useState<Catalog>(),
        [variables, setVariables] = useState<CoreSession['variables']>([])
    const [issues, setIssues] = useState<CoreSession['issues']>({ errors: [], warnings: [], notices: [] })
    const busy = useRef(false)
    const lookupMessage = useRef(t('wf.lookup'))
    useEffect(() => { lookupMessage.current = t('wf.lookup') }, [t])
    const prepared = useMemo(() => {
        try { return { initial: fromCore(old?.body ?? empty, connectors ?? []) } }
        catch (error) { return { error } }
    }, [old, connectors])
    const initial = prepared.initial
    function applyRevision(revision: Revision, warnings = revision.warnings) {
        load(revision)
        setIssues({
            errors: [],
            warnings: group(revision.body.draft, warnings, 'warning').map(issue => ({
                ...issue,
                nodeId: issue.nodeId ? 'core-' + issue.nodeId : '',
            })),
            notices: [],
        })
    }
    useEffect(() => {
        let live = true
        const warn = () => {
            if (live) void message.warning(lookupMessage.current)
        }
        // StrictMode cleans up the first mount before this microtask runs.
        queueMicrotask(() => {
            if (!live) return
            if (id)
                void api
                    .read(id)
                    .then((r) => {
                        if (live) applyRevision(r)
                    })
                    .catch((e) => {
                        if (live) fail(e)
                    })
            void catalog()
                .then((c) => {
                    if (live) setCatalog(c)
                })
                .catch(() => {
                    warn()
                    if (live) setCatalog([])
                })
            void variablesApi
                .list()
                .then((v) => {
                    if (live)
                        setVariables(
                            v
                                .filter((x) => can(x.access, 'execute') && (!x.workflows || (id && x.workflows.includes(id))))
                                .map((x) => ({
                                    name: x.name,
                                    description: x.description ?? '',
                                    kind: 'CONSTANT',
                                    secret: x.secret,
                                    valuePreview: null,
                                })),
                        )
                })
                .catch(warn)
        })
        return () => {
            live = false
        }
    }, [id])
    if (error || prepared.error)
        return (
            <>
                <Link to="/workflow">← {t('wf.title')}</Link>
                <Failure error={error ?? prepared.error} />
            </>
        )
    if (!initial || !connectors || (id && !old)) return <Spin />
    const save: CoreSession['save'] = async (meta, nodes, edges, bindings, open, mode = 'partial') => {
        if (busy.current) return
        busy.current = true
        let body = old?.body ?? empty
        function present(report: Report) {
            const locate = (i: CoreSession['issues']['errors'][number]) => ({
                ...i,
                nodeId: nodes.find((n) => aliasOf(n) === i.nodeId)?.id ?? '',
            })
            setIssues({
                errors: group(body.draft, report.errors ?? [], 'error').map(locate),
                warnings: group(body.draft, report.warnings ?? [], 'warning').map(locate),
                notices: [],
            })
            if (report.errors?.length || report.warnings?.length) open()
        }
        try {
            body = toCore(body, initial, connectors, { ...meta, nodes, edges, fieldBindings: bindings ?? [] })
            const report = await api.check(body, id)
            present(report)
            if (report.errors.length) return
            const saved = await api.save(body, old, mode === 'partial')
            if (!id)
                runWithoutUnsavedChangesGuard(() => navigate('/workflow/update/' + encodeURIComponent(saved.key), { replace: true }))
            else applyRevision(saved, saved.warnings.length ? saved.warnings : report.warnings)
            void message.success(t('wf.saved'))
        } catch (e) {
            if (id && e instanceof ApiFetchError && e.status === 412) {
                void message.warning(t('wf.stale'))
                try {
                    applyRevision(await api.read(id))
                } catch (reason) {
                    fail(reason)
                }
            } else if (e instanceof ApiFetchError && e.code === 'invalid-workflow') present(e.body as Report)
            else if (e instanceof ApiFetchError)
                void message.error((e.body as { detail?: string } | null)?.detail || e.code || t('wf.failed'))
            else void message.error(e instanceof Error ? e.message : t('wf.failed'))
        } finally {
            busy.current = false
        }
    }
    return (
        <CoreWorkflow.Provider
            value={{ initial, connectors, invokers: connectors.map((c) => c.invoker), variables, issues, save }}
        >
            <Workflow key={old?.etag ?? 'new'} />
        </CoreWorkflow.Provider>
    )
}
