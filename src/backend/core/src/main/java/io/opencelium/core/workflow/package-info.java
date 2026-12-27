/**
 * The workflows: the make, the read, the list, the change and the delete of the workflows, the check of a workflow
 * without a save, and the read and the change of the ACL entries of a workflow. A workflow is a resource with an ACL, and
 * its name is unique for its owner. The owner and the tenant admin have the highest access level on it, and an ACL entry
 * gives another OpenCelium user an access level. A read needs the access level view, a change and the check with the
 * workflow key need edit, a delete needs delete, and the 2 endpoints of the access need admin. After the delete of its
 * owner, a workflow belongs to the new owner.
 * <p>
 * <b>API for other features:</b> {@code WorkflowLookup} and its result {@code WorkflowRevision}. A feature that starts a
 * workflow, stops a run or shows a run record finds the workflow with it, for an OpenCelium user with the necessary access
 * level. A start and a stop also need a sender that the database confirms. The name {@code workflow::runs} opens
 * {@code WorkflowsForRuns} to the feature that gives a run its turn, and only that feature can have the name in its list,
 * because its 3 reads examine no access level. 2 of them tell which workflows permit only 1 open run, and if a workflow
 * permits only 1 run that waits or is open. The result of the third one, {@code WorkflowForStart}, has the owner of the
 * workflow, the connector of each node ({@code ConnectorUse}) and the references to global variables
 * ({@code GlobalVariableReference}), which that feature examines for the owner. It also has the nodes, the order and the
 * applied settings, which the engine needs. Each other type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Endpoints:</b>
 * <ul>
 * <li>{@code store.WorkflowController}: the make, the read and the delete of 1 workflow, the list of the workflows that an
 * OpenCelium user owns or that are shared with it, and the list of each workflow of the tenant for the tenant admin.</li>
 * <li>{@code edit.WorkflowEditController}: the change of the full workflow, and the change of some parts with a JSON
 * Patch.</li>
 * <li>{@code check.WorkflowCheckController}: the check of 1 workflow, which keeps nothing.</li>
 * <li>{@code access.WorkflowAccessController}: the read of the owner and the ACL entries of a workflow, and the change of 1
 * ACL entry.</li>
 * </ul>
 * <b>Parts</b>, each with the entry class that the other parts use:
 * <ul>
 * <li>{@code store}, {@code WorkflowService}: the examination of a workflow for an OpenCelium user, the make, the read,
 * the list, the replace and the delete, the stored workflows with their indexes, and the access level that each operation
 * needs. The document keeps the nodes, the order and the layout in the stored form of the name {@code tenant::json}, and
 * only the choices of the settings. It uses {@code rules} and {@code settings}. It takes the connectors that the OpenCelium
 * user can use, and the public items that an expression names, from the name {@code connector::workflows}, and the facts
 * of the global variables that a node names from the name {@code variables::workflows}. It gives {@code rules} the script
 * engine of the installation, when there is one. The document also keeps the names
 * of these global variables. It also gives the share service the owner and the ACL entries of a workflow, and replaces
 * them, through the contract of the feature {@code share}. {@code WorkflowFacts} implements the 2 contracts of the name
 * {@code variables::in-use}: it gives the workflows that use a global variable, and the workflow keys without access for
 * an OpenCelium user. For the 2 contracts, the access level view is sufficient. {@code StoredWorkflowLookup} implements
 * {@code WorkflowLookup} for the features of a run, and it reads no draft. {@code StoredWorkflowsForRuns} implements
 * {@code WorkflowsForRuns}: it reads the draft at a turn, and it calculates the applied settings. {@code WorkflowMove}
 * implements the contract of the name {@code user::owned-resources} with the steps of the name {@code share::move}: it
 * gives the workflows of a deleted OpenCelium user to a new owner.</li>
 * <li>{@code edit}: no entry class for other parts. It gives the order of the checks of a change, from the access to the
 * workflow name. It applies a JSON Patch to a workflow in memory, and then takes the steps of a change of the full
 * workflow. It uses {@code store}.</li>
 * <li>{@code check}: no entry class for other parts. It gives the errors and the warnings of the workflow of a request
 * as the response. It uses {@code store}.</li>
 * <li>{@code access}: no entry class for other parts. Each of its endpoints makes 1 call of the share service, which holds
 * the rules of a share, with the service of {@code store} as the shared resource.</li>
 * <li>{@code rules}, {@code WorkflowRules}: the rules of the fields of a workflow, of its settings and of its nodes, of the
 * order of the nodes, of the request, the scripts, the expressions with their placeholders, the references, the connector
 * and the global variables of the nodes, of the admin limits, and of the limits of the draft, each with its code. For a
 * change, they compare the settings and the nodes with the stored ones, and they are stricter for a sender who is not the
 * owner and who changes the order or a node. It takes the reader of a reference, the reader of an expression, the form of
 * the name of an input of a script, the contract of the script engine, which examines the code of a script, the reader of
 * the names in the path of a URL and the address of a URL from the module {@code execution}, and the rules of a number and
 * of a text that the database keeps from the name {@code tenant::json}.
 * It reads no connector, no global variable, no admin setting and no stored workflow: {@code store} gives it the usable
 * connectors, their public items, the facts of the global variables, the admin limits, the script engine, and the stored
 * settings and nodes with their order.</li>
 * <li>{@code settings}, {@code AppliedSettingsService}: the read of the admin settings, and the calculation of the settings
 * that the next run of a workflow uses. The part declares the 4 admin settings: the time zone of the tenant, and the 3
 * admin limits of the installation. It reads their values from the feature {@code settings}, and an admin changes them
 * through the settings API. It reads no stored workflow: {@code store} gives it the choices.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the strict reader of the JSON body of a workflow and of a JSON Patch
 * with their size limit, the comparison of 2 JSON values, the choices and the applied settings of a workflow, the values
 * of the admin settings with the setting keys of the admin limits, the check of a zone name, the form of the body of a
 * workflow in the OpenAPI document, the read form, the JSON form of the errors and the warnings, the error responses,
 * the line of the requests of each OpenCelium user, and the exception for scripts that got no check in time. It uses no
 * other part.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "settings", "share", "share::move", "tenant",
		"tenant::json", "connector::workflows", "user::owned-resources", "user::username-lookup",
		"variables::workflows", "variables::in-use" })
package io.opencelium.core.workflow;

import org.springframework.modulith.ApplicationModule;
