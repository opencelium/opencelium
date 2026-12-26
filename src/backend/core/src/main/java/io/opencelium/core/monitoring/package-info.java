/**
 * The run records of the workflows. A run record names the workflow, the sender and the times of 1 run, and it shows the
 * state of the run with the reasons of a failure.
 * <p>
 * <b>API for other features:</b> {@code RunService} keeps the run record of a new run, which waits for its start or
 * which failed at the checks before the run. It also examines who can stop a run, and keeps the stop. {@code RunView} is a run
 * record with the state of the moment, with its values {@code StartedBy}, {@code RunState}, {@code StopRequest},
 * {@code RunNode}, {@code NodeState} and {@code RunError}.
 * {@code RunResponse} is its JSON form, for each endpoint that answers with a run record.
 * <p>
 * <b>Contract for the engine:</b> {@code EngineReports} implements the reports of the module {@code common}. The engine
 * reports a refused job message, the start and the end of a run, and the start and the end of each node with it. No thread
 * of a run waits for the write of a run record.
 * <p>
 * <b>Endpoint:</b> {@code RunController}: the read of 1 run record. It needs the access level view on the workflow of the
 * run, which the workflow feature examines: a run record has no ACL entries of its own.
 * <p>
 * The feature keeps the run records in the collection {@code runs}, and no other feature reads or changes them. It starts
 * no run and gives no stop to the engine: the feature {@code dispatch} does that, and asks this feature for the run record.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "config", "tenant", "workflow" })
package io.opencelium.core.monitoring;

import org.springframework.modulith.ApplicationModule;
