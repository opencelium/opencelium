/**
 * The workflows: the check of a workflow without a save.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Parts</b>, each with the entry class that the other parts use:
 * <ul>
 * <li>{@code rules}, {@code WorkflowRules}: the rules of the fields of a workflow and of its nodes, and the limits of
 * its draft, each with its code.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the strict reader of the JSON body of a workflow. It uses no other
 * part.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = {})
package io.opencelium.core.workflow;

import org.springframework.modulith.ApplicationModule;
