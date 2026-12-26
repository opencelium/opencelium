package io.opencelium.core.dispatch.queue;

import java.util.List;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

/**
 * Gives back the space of a run in {@link WaitingRuns} when a report of the engine ends its wait. It stands between the
 * engine of core and the run records, which get each report without a change. The wait ends at the start of the flow. It
 * ends at a refused job message and at the end of the run too, because a run with a mistake has no start.
 * <p>
 * The space is free before the run record changes, so a run also gives it back when the database refuses that change. A
 * refused job message can name another run, because the engine cannot prove its run ID. The count is only for the engine in
 * this process, and between core and this engine nobody can change the bytes.
 */
final class WaitingRunReports implements RunReports {

	private final WaitingRuns waitingRuns;

	private final RunReports runRecords;

	/** @param runRecords gets each report after this object */
	WaitingRunReports(WaitingRuns waitingRuns, RunReports runRecords) {
		this.waitingRuns = waitingRuns;
		this.runRecords = runRecords;
	}

	@Override
	public void jobMessageRefused(String run) {
		waitingRuns.remove(run);
		runRecords.jobMessageRefused(run);
	}

	@Override
	public void runStarted(String run, List<String> nodes) {
		waitingRuns.remove(run);
		runRecords.runStarted(run, nodes);
	}

	@Override
	public void nodeStarted(String run, String alias) {
		runRecords.nodeStarted(run, alias);
	}

	@Override
	public void nodeEnded(NodeEndReport end) {
		runRecords.nodeEnded(end);
	}

	@Override
	public void runEnded(RunEndReport end) {
		waitingRuns.remove(end.run());
		runRecords.runEnded(end);
	}

}
