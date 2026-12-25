/**
 * The start of the runs of the workflows. The feature examines if the sender can start the workflow, and if the owner
 * of the workflow can do the run: the owner is not locked, it can use the connector of each node, and each required
 * item of these connectors has a value. It calculates the latest start time of the run, and asks the feature
 * {@code monitoring} for the run record, also for a run that failed at these checks. For a run that waits, it gathers the
 * data of the job message, gets the sealed bytes from the feature {@code secrets}, and gives them to the transport. A run
 * with a {@code request} node in a tenant with a global proxy, which the feature {@code proxy} gives, stays waiting and
 * goes to no transport, because the engine cannot use this proxy for such a node yet. The feature makes the engine that
 * runs in the process of core, and the transport to it. It also declares the installation settings with the limits of a
 * run: the longest wait for the start, the limits of the execution data (the values that the nodes of a run read from the
 * results of earlier nodes), the limits of the calculation of an expression, and the limit of the pages of a list that 1
 * node reads.
 * <p>
 * <b>API for other features:</b> {@code RunStartService}, the start of 1 workflow, for each trigger. The settings feature
 * collects the setting definitions as beans, and an installation admin reads and changes their values through the settings
 * API.
 * <p>
 * <b>Endpoints:</b> none. The feature {@code trigger} has the endpoint of the start.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "connector::runs", "monitoring", "proxy",
		"secrets::job-message", "settings", "tenant", "user::username-lookup", "workflow" })
package io.opencelium.core.dispatch;

import org.springframework.modulith.ApplicationModule;
