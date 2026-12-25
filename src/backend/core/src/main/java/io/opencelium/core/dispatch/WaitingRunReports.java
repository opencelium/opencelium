package io.opencelium.core.dispatch;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

/**
 * Gives back the space of a run in {@link WaitingRuns} when a report of the engine ends its wait. It stands between the
 * engine of core and the run records, which get each report without a change.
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
	public void runEnded(RunEndReport end) {
		waitingRuns.remove(end.run());
		runRecords.runEnded(end);
	}

}
