import { message } from 'antd'
import type { EntityDefinition } from '@/engine/entity/EntityDefinition'
import invokerWizardImage from '@assets/images/wizard/invoker.svg'
import { createEntityCommands } from '@/engine/entity/command/createEntityCommands.tsx'
import { i18n } from '@shared/i18n/config/i18n.ts'
import en from '@entities/invoker/i18n/en.json'
import de from '@entities/invoker/i18n/de.json'
import { resolveInvokerNames } from '@entities/invoker/command/resolvers/resolveInvokerNames'
import {
    isInvokerNameCharacterSetValid,
    isInvokerNameDotPlacementValid,
    isInvokerNameLengthValid,
    hasMeaningfulInvokerText,
    normalizeInvokerName,
    normalizeInvokerNameForComparison,
} from '@entities/invoker/lib/invokerName'
import type { Invoker, InvokerWithStoredRequiredData } from '@entities/invoker/model/types'
import { InvokerUploadButton } from '@entities/invoker/components/InvokerUploadButton'
import { InvokerDownloadAction } from '@entities/invoker/components/InvokerDownloadAction'
import { InvokerXmlEditAction } from '@entities/invoker/components/InvokerXmlEditAction'
import { pickInvokerFile, uploadInvoker } from '@entities/invoker/lib/uploadInvoker'
import { buildInvokerXml } from '@entities/invoker/lib/invokerXml'
import { keepStoredInvokerParts } from '@entities/invoker/lib/keepStoredInvokerParts'
import { fetchInvokerXml } from '@entities/invoker/lib/editInvokerXml'
import { readStoredRequiredData } from '@entities/invoker/lib/readStoredRequiredData'
import { mapInvokerToForm } from '@entities/invoker/lib/mapInvokerToForm'
import { downloadInvoker } from '@entities/invoker/lib/downloadInvoker'
import { installInvokersFromRepository } from '@entities/invoker/lib/installInvokersFromRepository'
import { notifyInstalledInvokers } from '@entities/invoker/lib/notifyInstalledInvokers'
import { errorBus } from '@shared/errors/api/errorBus'
import { buildActionAccess } from '@/engine/policy'
import { TruncatedTextCell } from '@shared/table/TruncatedTextCell'
import { notifyError } from '@shared/ui/feedback/notifyError'
import { areInvokerOperationBodyTypesValid } from '@entities/invoker/lib/invokerOperationValidation'

const baseKey = 'invoker'

/* ===============================
   DEFINITION
================================ */

export const invokerDefinition: EntityDefinition = {
    name: baseKey,
    plural: 'invokers',
    permissionComponent: 'INVOKER',

    routes: [
        { type: 'create' },
        { type: 'view' },
        { type: 'edit' },
        { type: 'list' },
    ],

    list: {
        titleKey: `${baseKey}.list.title`,
        subtitleKey: `${baseKey}.list.subTitle`,
        defaultSort: { field: 'name', direction: 'asc' },
        bulkDelete: {
            confirmMessage: (ids) => {
                const t = i18n.getFixedT(i18n.language, 'entities');
                return t(`${baseKey}.confirmation.delete.bulkMessage`, { count: ids.length });
            },
        },
        actions: [
            { type: 'view' },
            { type: 'update' },
            {
                type: 'custom',
                key: 'download',
                permissionAction: 'READ',
                render: (ctx) => <InvokerDownloadAction {...ctx} />,
            },
            {
                type: 'custom',
                key: 'edit-xml',
                permissionAction: 'UPDATE',
                render: (ctx) => <InvokerXmlEditAction {...ctx} />,
            },
            {
                type: 'delete',
                confirmMessage: (value, _entity, row) => {
                    const t = i18n.getFixedT(i18n.language, 'entities');
                    const name = (row as Invoker)?.name ?? value;
                    return t(`${baseKey}.confirmation.delete.byName`, { name });
                },
            },
        ],
        headerActions: [
            { key: 'upload', permissionAction: 'CREATE', render: () => <InvokerUploadButton /> },
        ],
    },

    i18n: { en, de },

    api: {
        baseUrl: '/invoker',
        identifierField: 'name',
        primaryKey: 'name',
        resolveIdentifier: resolveInvokerNames,

        completeRecord: async (record) => {
            const invoker = record as Invoker
            return { ...invoker, storedRequiredData: readStoredRequiredData(await fetchInvokerXml(invoker.name)) }
        },
        mapToForm: (model: InvokerWithStoredRequiredData) => mapInvokerToForm(model),

        mapToApi: ({ data }) => {
            const normalizedData = {
                ...data,
                name: normalizeInvokerName(data.name),
            }

            return {
                name: normalizedData.name,
                xml: buildInvokerXml(normalizedData as Record<string, unknown>),
            }
        },
        operations: {
            update: {
                method: 'POST',
                buildUrl: () => '/storage/invoker',
                buildBody: async (payload, identifier) => {
                    const { name, xml: builtXml } = payload as { name: string; xml: string }
                    const xml = keepStoredInvokerParts(builtXml, await fetchInvokerXml(identifier ?? name))
                    const body = new FormData()
                    body.append(
                        'file',
                        new File([xml], `${identifier}.xml`, { type: 'application/xml' }),
                    )
                    return body
                },
            },
        },
    },

    /* ===============================
       FIELDS
    ================================ */

    fields: [
        {
            name: 'name',
            type: 'string',
            readOnlyInModes: ['update'],
            ui: {
                component: 'input',
                props: {
                    autoFocus: true,
                    labelKey: `${baseKey}.fields.name.label`,
                },
            },
            validation: {
                required: true,
                custom: [
                    {
                        validate: isInvokerNameCharacterSetValid,
                        message: `${baseKey}.fields.name.errors.invalid_characters`,
                    },
                    {
                        validate: isInvokerNameDotPlacementValid,
                        message: `${baseKey}.fields.name.errors.invalid_period`,
                    },
                    {
                        validate: isInvokerNameLengthValid,
                        message: `${baseKey}.fields.name.errors.max_length`,
                    },
                    {
                        validate: (value: unknown) =>
                            normalizeInvokerName(value).length === 0 || hasMeaningfulInvokerText(value),
                        message: `${baseKey}.fields.name.errors.meaningful`,
                    },
                ],
                remote: {
                    url: `/invoker/exists/:name`,
                    method: 'GET',
                    map: (fieldValue) => ({
                        name: normalizeInvokerNameForComparison(fieldValue),
                    }),
                    transKey: `${baseKey}.fields.name.errors.name_already_exists`,
                    encodeParams: false,
                    skipIfUnchanged: true,
                    handleResponse: (data, error) => {
                        return !data.result;
                    }
                }
            },
            table: {
                width: '25%',
                visible: true,
                order: 1,
                sortable: true,
                searchable: true,
                labelKey: `${baseKey}.fields.name.label`,
                render: (_row, value) => <TruncatedTextCell value={value} />,
            },
        },
        {
            name: 'description',
            type: 'string',
            ui: {
                component: 'textarea',
                props: {
                    labelKey: `${baseKey}.fields.description.label`,
                },
            },
            validation: { max: 5000 },
            table: {
                width: '45%',
                visible: true,
                order: 2,
                labelKey: `${baseKey}.fields.description.label`,
                render: (_row, value) => <TruncatedTextCell value={value} />,
            },
        },
        {
            name: 'hint',
            type: 'string',
            ui: {
                component: 'input',
                props: {
                    labelKey: `${baseKey}.fields.hint.label`,
                },
            },
            validation: { max: 1000 },
        },
        {
            name: 'authType',
            type: 'string',
            ui: {
                component: 'select',
                props: {
                    autoFocus: true,
                    labelKey: `${baseKey}.fields.authType.label`,
                    options: [
                        { value: 'apikey', label: 'API Key' },
                        { value: 'basic', label: 'Basic' },
                        { value: 'endpointAuth', label: 'Endpoint Auth' },
                        { value: 'token', label: 'Token' },
                    ],
                },
            },
            validation: { required: true },
            table: {
                visible: true,
                order: 3,
                labelKey: `${baseKey}.fields.authType.label`,
                render: (_row, value) => <TruncatedTextCell value={value} />,
            },
        },
        {
            name: 'requiredData',
            label: `${baseKey}.fields.requiredData.label`,
            type: 'other',
            defaultValue: [],
            ui: {
                component: 'input',
                overrideKey: 'invokerRequiredDataEditor',
            },
            validation: {
                required: true,
                custom: [
                    {
                        validate: (value: unknown[]) => Array.isArray(value) && value.length > 0,
                        message: `${baseKey}.fields.requiredData.errors.required`,
                    },
                    {
                        validate: (value: unknown[]) =>
                            !Array.isArray(value) || value.every((item) => {
                                if (!item || typeof item !== 'object') return false
                                return hasMeaningfulInvokerText(
                                    (item as { name?: unknown }).name,
                                )
                            }),
                        message: `${baseKey}.fields.requiredData.errors.meaningfulName`,
                    },
                ],
            },
        },
        {
            name: 'operations',
            label: `${baseKey}.fields.operations.label`,
            type: 'other',
            defaultValue: [],
            ui: {
                component: 'input',
                overrideKey: 'invokerOperationsEditor',
            },
            validation: {
                required: true,
                custom: [
                    {
                        validate: (value: unknown[]) => Array.isArray(value) && value.length > 0,
                        message: `${baseKey}.fields.operations.errors.required`,
                    },
                    {
                        validate: (value: unknown[]) =>
                            !Array.isArray(value) ||
                            value.every(
                                (op: any) =>
                                    typeof op?.name === 'string' && op.name.trim().length > 0 &&
                                    typeof op?.endpoint === 'string' && op.endpoint.trim().length > 0
                            ),
                        message: `${baseKey}.fields.operations.errors.incompleteOperations`,
                    },
                    {
                        validate: (value: unknown[]) =>
                            !Array.isArray(value) || value.every((item) => {
                                if (!item || typeof item !== 'object') return false
                                const operation = item as {
                                    name?: unknown
                                    endpoint?: unknown
                                }
                                return hasMeaningfulInvokerText(operation.name) &&
                                    hasMeaningfulInvokerText(operation.endpoint)
                            }),
                        message: `${baseKey}.fields.operations.errors.meaningfulValues`,
                    },
                    {
                        validate: (value: unknown[]) =>
                            !Array.isArray(value) ||
                            value.some((op: any) => op?.testConnection === true),
                        message: `${baseKey}.fields.operations.errors.noTestOperation`,
                    },
                    {
                        validate: areInvokerOperationBodyTypesValid,
                        message: `${baseKey}.fields.operations.errors.bodyTypeMismatch`,
                    },
                ],
            },
            table: {
                visible: true,
                order: 4,
                labelKey: `${baseKey}.fields.operations.label`,
                mapToValue: (_row, raw) => {
                    if (!Array.isArray(raw)) return '';
                    return raw
                        .map((op) => (op && typeof op === 'object' && 'name' in op ? String((op as { name?: unknown }).name ?? '') : ''))
                        .filter(Boolean)
                        .join(', ');
                },
                render: (_row, value) => <TruncatedTextCell value={value} />,
            },
        },
    ],

    /* ===============================
       SECTIONS
    ================================ */

    sections: [
        {
            id: 'general-data',
            fields: ['name', 'description', 'hint'],
        },
        {
            id: 'authentication',
            fields: ['authType', 'requiredData'],
        },
        {
            id: 'operations',
            fields: ['operations'],
        },
    ],

    /* ===============================
       WIZARD
    ================================ */

    wizard: {
        image: invokerWizardImage as string,
        modes: {
            create: {
                header: `${baseKey}.wizard.modes.create.header`,
                subheader: `${baseKey}.wizard.modes.create.subheader`,
                successMessage: `${baseKey}.wizard.modes.create.successMessage`,
                getSuccessMessage: (formData: Invoker) => {
                    const t = i18n.getFixedT(i18n.language, 'entities');
                    return t(`${baseKey}.wizard.modes.create.successMessage`, {name: formData.name});
                }
            },
            view: {
                header: `${baseKey}.wizard.modes.view.header`,
                subheader: `${baseKey}.wizard.modes.view.subheader`,
            },
            update: {
                header: `${baseKey}.wizard.modes.update.header`,
                subheader: `${baseKey}.wizard.modes.update.subheader`,
                successMessage: `${baseKey}.wizard.modes.update.successMessage`,
                requiresMasterPassword: true,
            },
        },

        recommendations: [
            {
                title: `${baseKey}.wizard.recommendations.1`,
                link: '/invoker/create',
            },
            {
                title: `${baseKey}.wizard.recommendations.2`,
                link: '/connector/create',
            },
        ],

        steps: [
            {
                id: 'general-data',
                header: `${baseKey}.wizard.steps.general-data.header`,
                subheader: `${baseKey}.wizard.steps.general-data.subheader`,
                sectionIds: ['general-data'],
                validateFields: ['name'],
            },
            {
                id: 'authentication',
                header: `${baseKey}.wizard.steps.authentication.header`,
                subheader: `${baseKey}.wizard.steps.authentication.subheader`,
                sectionIds: ['authentication'],
                validateFields: ['authType', 'requiredData'],
            },
            {
                id: 'operations',
                header: `${baseKey}.wizard.steps.operations.header`,
                subheader: `${baseKey}.wizard.steps.operations.subheader`,
                sectionIds: ['operations'],
                validateFields: ['operations'],
            },
        ],
    },

    /* ===============================
       COMMANDS
    ================================ */

    commands: (def) => ([
        ...createEntityCommands({
            def,
            config: { include: ['create', 'delete', 'list', 'view'] },
            dsl: {
                delete: {
                    by: [
                        {
                            field: 'name',
                            resolve: resolveInvokerNames,
                            customPath: true,
                            confirmMessage: (name) => {
                                const t = i18n.getFixedT(i18n.language, 'entities')
                                return t(`${baseKey}.confirmation.delete.byName`, { name })
                            },
                        },
                    ],
                },
                view: {
                    by: [
                        { field: 'name', resolve: resolveInvokerNames, customPath: true },
                    ],
                },
            },
        }),
        {
            type: 'literal',
            value: 'upload',
            group: 'create',
            icon: 'upload',
            description: 'commandPalette.descriptions.uploadInvoker',
            children: [
                {
                    type: 'literal',
                    value: 'invoker',
                    icon: 'upload',
                    description: 'commandPalette.descriptions.uploadInvoker',
                    // The outer "upload" literal is shared/merged with other entities'
                    // upload commands (e.g. connectionTemplate) — access must live here.
                    access: buildActionAccess('INVOKER', 'CREATE'),
                    execute: async (_, ctx) => {
                        const tEntities = i18n.getFixedT(i18n.language, 'entities')
                        const file = await pickInvokerFile()
                        if (!file) return

                        ctx.setLoading(true)
                        try {
                            const result = await uploadInvoker(file, () =>
                                ctx.confirm({
                                    title: tEntities('invoker.list.upload.confirmReplace.title'),
                                    message: tEntities('invoker.list.upload.confirmReplace.message'),
                                }),
                            )
                            switch (result.status) {
                                case 'uploaded':
                                    message.success(
                                        tEntities('invoker.list.upload.success', { name: file.name }),
                                    )
                                    ctx.setInputValue('')
                                    break
                                case 'uploadedArchive':
                                    message.success(
                                        tEntities('invoker.list.upload.successArchive', {
                                            name: file.name,
                                            count: result.ids.length,
                                        }),
                                    )
                                    ctx.setInputValue('')
                                    break
                                case 'emptyArchive':
                                    notifyError(tEntities('invoker.list.upload.emptyArchive'))
                                    break
                                case 'cancelled':
                                    break
                                case 'invalidType':
                                    notifyError(tEntities('invoker.list.upload.invalidType'))
                                    break
                                case 'tooLarge':
                                    notifyError(tEntities('invoker.list.upload.tooLarge'))
                                    break
                                case 'archiveTooLarge':
                                    notifyError(tEntities('invoker.list.upload.archiveTooLarge'))
                                    break
                                default: {
                                    const _exhaustive: never = result
                                    return _exhaustive
                                }
                            }
                        } catch (err) {
                            console.error(err)
                            notifyError(tEntities('invoker.list.upload.error'))
                        } finally {
                            ctx.setLoading(false)
                        }
                    },
                },
            ],
        },
        {
            type: 'literal',
            value: 'install',
            group: 'create',
            icon: 'download',
            description: 'commandPalette.descriptions.installOnlineInvokers',
            children: [
                {
                    type: 'literal',
                    value: 'online-invokers',
                    aliases: ['invokers', 'remote-invokers'],
                    icon: 'download',
                    description: 'commandPalette.descriptions.installOnlineInvokers',
                    access: buildActionAccess('INVOKER', 'CREATE'),
                    execute: async (_, ctx) => {
                        ctx.setLoading(true)
                        try {
                            const outcome = await installInvokersFromRepository()
                            if (outcome.status === 'error') {
                                errorBus.emit(outcome.error)
                                return
                            }
                            notifyInstalledInvokers(outcome.result)
                            ctx.setInputValue('')
                        } finally {
                            ctx.setLoading(false)
                        }
                    },
                },
            ],
        },
        {
            type: 'literal',
            value: 'download',
            aliases: ['export'],
            group: 'manage',
            icon: 'download',
            description: 'commandPalette.descriptions.downloadInvoker',
            children: [
                {
                    type: 'literal',
                    value: 'invoker',
                    icon: 'download',
                    description: 'commandPalette.descriptions.downloadInvoker',
                    children: [
                        {
                            type: 'literal',
                            value: 'by',
                            children: [
                                {
                                    type: 'literal',
                                    value: 'name',
                                    children: [
                                        {
                                            type: 'entity',
                                            name: 'identifier',
                                            resolve: resolveInvokerNames,
                                            execute: async (args, ctx) => {
                                                const tEntities = i18n.getFixedT(i18n.language, 'entities')
                                                const name = args.identifier as string
                                                ctx.setLoading(true)
                                                try {
                                                    const downloaded = await downloadInvoker(name)
                                                    message.success(
                                                        tEntities('invoker.list.download.success', { name: downloaded }),
                                                    )
                                                } catch (err) {
                                                    console.error(err)
                                                    notifyError(tEntities('invoker.list.download.error'))
                                                } finally {
                                                    ctx.setLoading(false)
                                                }
                                            },
                                        },
                                    ],
                                },
                            ],
                        },
                    ],
                },
            ],
        },
    ]),
}
