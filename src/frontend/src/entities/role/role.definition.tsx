import type { EntityDefinition } from '@/engine/entity/EntityDefinition'
import {createEntityCommands} from "@/engine/entity/command/createEntityCommands.tsx";
import en from "@entities/role/i18n/en.json";
import de from "@entities/role/i18n/de.json";
import es from "@entities/role/i18n/es.json";
import fr from "@entities/role/i18n/fr.json";
import it from "@entities/role/i18n/it.json";
import {resolveRoleNames} from "@entities/role/command/resolvers/resolveRoleNames.ts";
import type {Component, Role, RoleUpdateDTO} from "@entities/role/model/types.ts";
import {store} from "@app/store/store.ts";
import {i18n} from "@shared/i18n/config/i18n.ts";
import {resolveRoleIds} from "@entities/role/command/resolvers/resolveRoleId.ts";
import {findRoleIdByName} from "@entities/role/command/roleCache.ts";
import {ROLE_TAG} from "@entities/role/api/role.tags.ts";
import {roleApi} from "@entities/role/api/roleApi.ts";
import {selectAuthUser} from "@entities/auth/model/authSelectors.ts";
import { TruncatedTextCell } from '@shared/table/TruncatedTextCell'
import { RoleNameCell } from '@entities/role/ui/RoleNameCell'
import { RoleWizardImage } from '@entities/role/ui/RoleWizardImage'
import { deleteRoleIcon, hasRoleIconFile, shouldDeleteRoleIcon, uploadRoleIcon } from '@entities/role/model/roleIconUpload'

const baseKey = 'role';

const resolveRoleId = (value: string): string => {
    if (/^\d+$/.test(value)) return value
    return String(findRoleIdByName(value) ?? value)
}

const buildRoleFetchUrl = (value: string): string =>
    `/role/${encodeURIComponent(resolveRoleId(value))}`

const buildRolePageUrl = (value: string): string =>
    `/${baseKey}/update/${encodeURIComponent(resolveRoleId(value))}`

const buildRoleViewPageUrl = (value: string): string =>
    `/${baseKey}/view/${encodeURIComponent(resolveRoleId(value))}`

export const roleDefinition: EntityDefinition = {
    name: baseKey,
    permissionComponent: 'USERGROUP',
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
        bulkDelete: true,
        actions: [
            { type: 'view' },
            { type: 'update' },
            {
                type: 'delete',
                confirmMessage: (_value, _entity, row) => {
                    const t = i18n.getFixedT(i18n.language, 'entities');
                    return t(`${baseKey}.list.confirmDelete.message`, { name: (row as Role).name });
                },
                disabledReason: (row) => {
                    const currentUser = selectAuthUser(store.getState());
                    if (!currentUser) return null;
                    const ownGroupId = currentUser.userGroup?.groupId;
                    if (ownGroupId == null) return null;
                    if ((row as Role).groupId !== ownGroupId) return null;
                    const t = i18n.getFixedT(i18n.language, 'entities');
                    return t(`${baseKey}.actions.delete.cannotDeleteOwnRole`);
                },
            },
        ],
    },
    i18n: {
        en,
        de,
        es,
        fr,
        it,
    },
    api: {
        baseUrl: '/role',
        identifierField: 'name',
        primaryKey: 'groupId',
        resolveIdentifier: resolveRoleNames,
        mapToForm: (roleModel: Role): RoleUpdateDTO => {
            return {
                ...roleModel,
                components: roleModel.components.map(c => c.componentId),
                mappedComponents: roleModel.components,
                // Snapshot the saved icon so the PUT can echo it back unchanged; the
                // wizard image's `icon` field then carries the user's pending change.
                iconOriginal: roleModel.icon,
            }
        },
        mapToApi: ({data: {mappedComponents, iconOriginal, ...formData}}: {data: RoleUpdateDTO}): Role => {
            return {
                ...formData,
                // The API reads `icon` back as a storage path ("./storage/files/<file>") but
                // persists the bare filename, so echoing the fetched value straight back would
                // nest the prefix on every save. Icon changes run as after-actions against the
                // dedicated icon endpoints; the PUT only has to preserve the saved one.
                icon: iconOriginal ? iconOriginal.split('/').pop() ?? null : null,
                components: mappedComponents,
            }
        },
        // The wizard edits two things the backend splits across two endpoints, so a
        // submit is two writes: PUT /role/{id} owns name/description/icon, and
        // PUT /role/{id}/component owns the component/permission matrix. Details go
        // first as the main mutation, so a rejected name (RoleExistsException) stops
        // the submit before any permission is rewritten.
        actions: {
            saveComponents: {
                url: (ctx) => `/role/${ctx.identifier}/component`,
                method: 'PUT',
                // The same payload both times: each endpoint reads the part of the
                // UserRoleResource it owns and ignores the rest.
                mapBody: (ctx) => ctx.payload,
            },
            uploadIcon: {
                execute: uploadRoleIcon,
                condition: hasRoleIconFile,
                bestEffort: true,
                errorMessageKey: `${baseKey}.lifecycle.uploadIcon.failed`,
            },
            deleteIcon: {
                execute: deleteRoleIcon,
                condition: shouldDeleteRoleIcon,
                bestEffort: true,
                errorMessageKey: `${baseKey}.lifecycle.deleteIcon.failed`,
            },
        },
        lifecycle: {
            create: {
                after: ['uploadIcon'],
            },
            update: {
                after: ['saveComponents', 'uploadIcon', 'deleteIcon'],
            },
        },
    },

    /* ===============================
       FIELDS
    ============================== */

    fields: [
        // Group Details
        {
            name: 'name',
            type: 'string',
            ui: {
                component: 'input',
                props: {
                    autoFocus: true,
                    labelKey: `${baseKey}.fields.name.label`
                }
            },
            validation: {
                required: true,
                max: 255,
                remote: {
                    url: `/role/exists/:name`,
                    method: 'GET',
                    // Map helps to bind the current field value to the request body
                    map: (fieldValue) => ({ name: fieldValue }),
                    transKey: `${baseKey}.fields.name.errors.name_already_exists`,
                    encodeParams: false,
                    // On update the role's own name already exists — only re-check
                    // uniqueness when the value actually changed from the loaded record.
                    skipIfUnchanged: true,
                    handleResponse: (data, error) => {
                        return !data.result;
                    }
                }
            },
            table: {
                width: '30%',
                visible: true,
                order: 1,
                sortable: true,
                searchable: true,
                labelKey: `${baseKey}.fields.name.label`,
                render: (row, value) => <RoleNameCell row={row as Role} value={value} />,
            },
        },
        {
            name: 'description',
            type: 'string',
            ui: {
                component: 'textarea',
                props: {
                    labelKey: `${baseKey}.fields.description.label`
                }
            },
            validation: {
                max: 5000,
            },
            table: {
                width: '50%',
                visible: true,
                order: 2,
                searchable: true,
                labelKey: `${baseKey}.fields.description.label`,
                render: (_row, value) => <TruncatedTextCell value={value} />,
            },
        },

        {
            // Edited from the wizard's top-right image (RoleWizardImage), not as a form
            // field — so it is intentionally left out of every section.
            name: 'icon',
            type: 'file',
            defaultValue: null,
            ui: {
                component: 'file-dropzone',
            },
        },
        {
            // Hidden companion holding the saved icon path; carried in form state so
            // mapToApi can preserve it and the delete after-action can tell whether
            // there was an icon to remove.
            name: 'iconOriginal',
            type: 'file',
            defaultValue: null,
            ui: {
                component: 'input',
            },
        },

        //Components
        {
            name: 'components',
            type: 'array',
            ui: {
                component: 'select',
                props: {
                    labelKey: `${baseKey}.fields.components.label`,
                    asyncOptions: {
                        url: '/component/all',
                        map: (data: Component[]) => data.map(item => ({
                            value: item.componentId,
                            label: item.name
                        }))
                    },
                    multiple: true,
                }
            },
            validation: {
                required: true,
            },
            table: {
                width: '30%',
                visible: true,
                order: 3,
                searchable: true,
                labelKey: `${baseKey}.fields.components.label`,
                mapToValue: (_row, raw) => {
                    if (!Array.isArray(raw)) return '';
                    return raw
                        .map((c) => (c && typeof c === 'object' && 'name' in c ? String((c as { name?: unknown }).name ?? '') : ''))
                        .filter(Boolean)
                        .join(', ');
                },
                render: (_row, value) => <TruncatedTextCell value={value} />,
            },
        },
        {
            name: 'mappedComponents',
            label: `${baseKey}.fields.permissions.label`,
            type: 'other',
            ui: {
                component: 'input',
                overrideKey: 'permissionEditor',
            },
            validation: {
                custom: [
                    {
                        validate: (value) =>
                            Array.isArray(value) &&
                            value.every(item => item.permissions?.length > 0),

                        message: `${baseKey}.fields.permissions.errors.required`,
                    }
                ]
            }
        },
    ],

    /* ===============================
       SECTIONS
    ============================== */

    sections: [
        {
            id: 'group-details',
            fields: [
                'name',
                'description',
            ]
        },{
            id: 'permissions',
            fields: ['components', 'mappedComponents']
        }
    ],

    /* ===============================
       WIZARD
    ============================== */

    wizard: {
        imageField: 'icon',
        renderImage: RoleWizardImage,

        modes: {
            create: {
                header: `${baseKey}.wizard.modes.create.header`,
                subheader: `${baseKey}.wizard.modes.create.subheader`,
                successMessage: `${baseKey}.wizard.modes.create.successMessage`,
                getSuccessMessage: (formData: RoleUpdateDTO) => {
                    const t = i18n.getFixedT(i18n.language, 'entities');
                    return t(`${baseKey}.wizard.modes.create.successMessage`, { name: formData.name });
                },
            },
            update: {
                header: `${baseKey}.wizard.modes.update.header`,
                subheader: `${baseKey}.wizard.modes.update.subheader`,
                successMessage: `${baseKey}.wizard.modes.update.successMessage`,
                getSuccessMessage: (formData: RoleUpdateDTO) => {
                    const t = i18n.getFixedT(i18n.language, 'entities');
                    return t(`${baseKey}.wizard.modes.update.successMessage`, { name: formData.name });
                },
            },
            view: {
                header: `${baseKey}.wizard.modes.view.header`,
                subheader: `${baseKey}.wizard.modes.view.header`,
            }
        },

        recommendations: [
            {
                title: `${baseKey}.wizard.recommendations.1`,
                link: '/connector/create'
            },
            {
                title: `${baseKey}.wizard.recommendations.2`,
                link: '/workflow/create'
            },
        ],

        steps: [
            {
                id: 'group-details',
                header: `${baseKey}.wizard.steps.group-details.header`,
                subheader: `${baseKey}.wizard.steps.group-details.subheader`,
                sectionIds: ['group-details'],
                validateFields: ['name', 'description'],
            },{
                id: 'permissions',
                header: `${baseKey}.wizard.steps.permissions.header`,
                subheader: `${baseKey}.wizard.steps.permissions.subheader`,
                sectionIds: ['permissions'],
                validateFields: ['components', 'mappedComponents']
            },
        ]
    },
    commands: (def) => (
        [
            ...createEntityCommands({def, config: {}, dsl: {
                    update: {
                        by: [
                            {
                                field: 'name',
                                resolve: resolveRoleNames,
                                buildFetchUrl: (_def, value) => buildRoleFetchUrl(value),
                                buildNavigationUrl: (_def, value) => buildRolePageUrl(value),
                            },
                            {
                                field: 'id',
                                resolve: resolveRoleIds,
                                customPath: true,
                                buildFetchUrl: (_def, value) => buildRoleFetchUrl(value),
                                buildNavigationUrl: (_def, value) => buildRolePageUrl(value),
                            }
                        ]
                    },
                    delete: {
                        by: [
                            {
                                field: 'id',
                                resolve: resolveRoleIds,
                                customPath: true,
                                buildDeleteUrl: (_def, value) => buildRoleFetchUrl(value),
                                afterDelete: async () => {
                                    await store.dispatch(
                                        roleApi.util.invalidateTags([
                                            { type: ROLE_TAG, id: 'LIST' }
                                        ])
                                    );
                                },
                                confirmMessage: (id) => {
                                    const t = i18n.getFixedT(i18n.language, 'entities');
                                    return t(`${baseKey}.confirmation.delete.byId`, {id});
                                }
                            },
                            {
                                field: 'name',
                                resolve: resolveRoleNames,
                                buildDeleteUrl: (_def, value) => buildRoleFetchUrl(value),
                                confirmMessage: (name) => {
                                    const t = i18n.getFixedT(i18n.language, 'entities');
                                    return t(`${baseKey}.confirmation.delete.byName`, {name});
                                }
                            }
                        ]
                    },
                    view: {
                        by: [
                            {
                                field: 'id',
                                resolve: resolveRoleIds,
                                customPath: true,
                                buildFetchUrl: (_def, value) => buildRoleFetchUrl(value),
                                buildNavigationUrl: (_def, value) => buildRoleViewPageUrl(value),
                            },
                            {
                                field: 'name',
                                resolve: resolveRoleNames,
                                buildFetchUrl: (_def, value) => buildRoleFetchUrl(value),
                                buildNavigationUrl: (_def, value) => buildRoleViewPageUrl(value),
                            }
                        ]
                    }
                }})
        ]
    )
}
