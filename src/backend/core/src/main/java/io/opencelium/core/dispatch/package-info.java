/**
 * The start and the stop of the runs of the workflows. A start examines if the sender can start the workflow, if the settings
 * of the workflow permit a run at this moment, and if the run queue has space. Then it calculates the latest start time of
 * the run, and asks the feature {@code monitoring} for the run record of a run that waits. The run records are the queue, so
 * the waiting runs stay after a restart, and each core instance can give them a turn. The run that waits longest gets its
 * turn first, when a core instance has a free place. A run uses this
 * place until its end, because the open runs share the memory of the process. Only 2 turns are open at the same time in a
 * core instance, because a turn holds the full workflow and its job message in memory. When the settings of a workflow permit
 * only 1 open run, its next run waits for the end of the open one, in all core instances together. It uses no place, and the
 * later runs of the other workflows get their turns before it. In the cloud mode, each tenant can have only a limited number
 * of open runs, also in all core instances together. The next free place goes to the tenant that waits longest for a turn.
 * <p>
 * At its turn, the feature reads the last saved version of the workflow, and examines if the sender is not locked and if the
 * owner of the workflow can do the run: the owner is not locked, it can use the connector of each node and each global
 * variable that a node names, and each required item of these connectors has a value. With an error, it asks the feature
 * {@code monitoring} to fail the run. Without one, it gathers the data of the job message, also the global proxy for the
 * nodes that send a request without a connector, gets the sealed bytes from the feature {@code secrets}, and gives them to
 * the transport. It limits the size of 1 job message.
 * <p>
 * For a stop, it asks the feature {@code monitoring} to keep the stop in the run record, and then gives the stop to the
 * transport. The watch asks the feature {@code monitoring} at a short interval to write the states and the signs of life of
 * the open runs of this process. It gives the transport each stop in their run records, so a stop also works through
 * another core instance. It stops each run that is cut off from its own run record, because a read shows such a run as
 * failed now or soon. At the end of core, the queue gives no new turn, the feature lets the engine end the open runs, and
 * then it writes their last states. The feature makes the engine that runs in the process of core, and the transport to it,
 * which a turn uses only while the settings have no broker host. It also declares the installation settings with the limits
 * of the runs: the most open runs of a process and of a tenant, the most waiting runs of a tenant and of a workflow, the
 * longest wait for the start, the limit of the size of a job message, the limits of the execution data (the values that the
 * nodes of a run read from the results of earlier nodes), the limits of the calculation of an expression, the limits of a
 * script, and the limit of the pages of a list that 1 node reads.
 * <p>
 * <b>API for other features:</b> {@code RunStartService}, the start of 1 workflow, for each trigger, with its
 * {@code RunStartResult}. {@code RunStopService} is the stop of 1 run, with its {@code RunStopResult}. The settings feature
 * collects the setting definitions as beans, and an installation admin reads and changes their values through the settings
 * API. Each other type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Endpoints:</b> none. The feature {@code trigger} has the endpoints of the start and of the stop.
 * <p>
 * <b>Parts:</b>
 * <ul>
 * <li>{@code queue}: implements the start, and gives the runs their turns with {@code RunQueue} and {@code RunTurn}. It has
 * the places of the open runs, {@code RunPlaces}, and the rule for the second start of a workflow and for the open runs of a
 * tenant at the turns, {@code SecondStartRule}. {@code RunQueuesRepository} keeps the tenants with waiting runs in the
 * collection {@code run_queues}, which is data of the installation.
 * It also makes the engine of core and the transport to it. It uses
 * {@code job}.</li>
 * <li>{@code job}, {@code RunJobs}: examines a run at its turn, which also gives the data of its connectors and global
 * variables, and makes the job message from this data.</li>
 * <li>{@code watch}: implements the stop, and has the watch of the open runs and their planned stop at the end of core.
 * No other part uses it.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the setting definitions with the limits of a run, and the sequence in
 * which the parts stop at the end of core. It uses no part, and this package uses no sub-package.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "connector::runs", "monitoring", "proxy::runs",
		"secrets::job-message", "settings", "tenant", "user::username-lookup", "variables::runs", "workflow",
		"workflow::runs" })
package io.opencelium.core.dispatch;

import org.springframework.modulith.ApplicationModule;
