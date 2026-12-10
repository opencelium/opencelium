import React from 'react';
import { entityRegistry } from "@/engine/entity/EntityRegistry.ts";
import { EntityWizard } from "@/engine/entity/runtime/EntityWizard.tsx";
import { useWizardInitialValues } from './useWizardInitialValues';
import { WizardRecordFallback } from './WizardRecordFallback';

interface Props {
    entityName: string;
    identifier: string;
    initialRecord?: any;
}

export const GenericViewWizard: React.FC<Props> =
    ({
         entityName,
         identifier,
         initialRecord,
    }) => {
    const entity = entityRegistry.get(entityName);

    const values = useWizardInitialValues(entity, initialRecord);
    if (values.status !== 'ready') return <WizardRecordFallback state={values} />;

    return (
        <EntityWizard
            readOnly={true}
            entityName={entityName}
            mode="view"
            initialValues={values.initialValues}
            header={entity.wizard.modes?.view?.header || `${entity.name}: ${identifier}`}
            subheader={entity.wizard.modes?.view?.subheader}
        />
    );
};
