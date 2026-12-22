/**
 * The workflows: the check of a workflow without a save.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Endpoints:</b> {@code check.WorkflowCheckController}: the check of 1 workflow, which keeps nothing.
 * <p>
 * <b>Parts</b>, each with the entry class that the other parts use:
 * <ul>
 * <li>{@code check}: no entry class for other parts. It reads the body of the request up to the size limit and gives
 * the errors and the warnings of the workflow as the response. It uses {@code rules}.</li>
 * <li>{@code rules}, {@code WorkflowRules}: the rules of the fields of a workflow and of its nodes, of the order of the
 * nodes, and of the limits of the draft, each with its code.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the strict reader of the JSON body of a workflow with its size
 * limit, and the error responses. It uses no other part.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "config" })
package io.opencelium.core.workflow;

import org.springframework.modulith.ApplicationModule;
