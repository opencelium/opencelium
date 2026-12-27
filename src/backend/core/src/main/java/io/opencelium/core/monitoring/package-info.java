/**
 * The run records of the workflows. A run record names the workflow, the sender and the times of 1 run, and it shows the
 * state of the run with the reasons of a failure.
 * <p>
 * <b>API for other features:</b> {@code RunService} keeps the run record of a new run, which waits for its turn. It finds
 * the workflows with an open run and the run that waits longest, {@code WaitingRun}, it counts the waiting runs of the
 * tenant and of 1 workflow, and it gives a run its turn 1 time, with the result {@code RunAtItsTurn}. With its start or with
 * its turn, a run can reserve its workflow, and with its turn also 1 of the places that its tenant has for its open runs.
 * Until the end of the run, the database then refuses each new run and each turn with the same reservation;
 * {@code TurnDecision} tells a refused turn apart from a run that waits no more. The service also
 * tells if a run of 1 workflow waits or is open. It keeps the version of the workflow and a failure at the turn. It also
 * examines who can stop a run, and keeps the stop. {@code RunView} is a run record with
 * the state of the moment, with its values {@code WorkflowOfRun}, {@code StartedBy}, {@code RunState}, {@code StopRequest},
 * {@code RunNode}, {@code NodeState} and {@code RunError}.
 * {@code RunResponse} is its JSON form, for each endpoint that answers with a run record. {@code OpenRunRecords} writes
 * the changes and the signs of life of the runs of this process to their run records, and finds the stops of these runs,
 * also the ones through another core instance. It also finds each run that must stop, because its own run record took no
 * write for some minutes or has an end already.
 * <p>
 * <b>Contract for the engine:</b> {@code EngineReports} implements the reports of the module {@code common}. The engine
 * reports a refused job message, the start and the end of a run, and the start and the end of each node with it. No thread
 * of a run waits for the write of a run record. The start and the end of a run each start a write at once. The states of the
 * nodes, and each write that the database did not accept, wait in memory for the next call of {@code OpenRunRecords}.
 * <p>
 * <b>Contract for the feature that gives the turns:</b> {@code RunEndListener} learns that the end of a run is in the
 * database. The feature {@code dispatch} implements it.
 * <p>
 * <b>Lost processes:</b> a run that had its turn and whose last sign of life is too old is failed, also when it did not
 * start yet. Each read calculates the state, and no later write changes it. The search for the workflows with an open run
 * writes the calculated end into the run record first, and also the one of a run without a turn at its latest start time. The
 * question for a run of 1 workflow does the same for this workflow. So such a run holds no other run. Only a damaged run
 * record gets no end, and its run holds its place of the tenant and the runs and the starts of its own workflow.
 * <p>
 * <b>Endpoint:</b> {@code RunController}: the read of 1 run record. It needs the access level view on the workflow of the
 * run, which the workflow feature examines: a run record has no ACL entries of its own.
 * <p>
 * The feature keeps the run records in the collection {@code runs}, and no other feature reads or changes them. It starts
 * no run, it does not decide which run gets a turn or a reservation, and it gives no stop to the engine: the feature
 * {@code dispatch} does that, and asks this feature for the run record.
 * This feature has no timer either: {@code dispatch} calls {@code OpenRunRecords} at a short interval.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "config", "tenant", "workflow" })
package io.opencelium.core.monitoring;

import org.springframework.modulith.ApplicationModule;
