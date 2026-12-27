package io.opencelium.core.dispatch.queue;

import java.util.List;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

/**
 * Gives the place of a run back when the engine of this process reports that the run is over, and then wakes the queue. The
 * run records get each report first. The place comes back also when they fail to take the report, because a lost place would
 * hold the waiting runs until a restart of core.
 * <p>
 * The engine reports the end of each run whose job message it could open, also of a run that it never starts. The only other
 * report without a later one is a refused job message. Its run ID is the one of the run in its turn, because the transport
 * gives the engine the bytes of core without a change.
 */
final class ReportsWithPlaces implements RunReports {

	private final RunReports runRecords;

	private final RunPlaces places;

	private final QueueSignal signal;

	/** @param runRecords gets each report too */
	ReportsWithPlaces(RunReports runRecords, RunPlaces places, QueueSignal signal) {
		this.runRecords = runRecords;
		this.places = places;
		this.signal = signal;
	}

	@Override
	public void jobMessageRefused(String run) {
		try {
			runRecords.jobMessageRefused(run);
		}
		finally {
			giveBackThePlaceOf(run);
		}
	}

	@Override
	public void runStarted(String run, List<String> nodes) {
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
		try {
			runRecords.runEnded(end);
		}
		finally {
			giveBackThePlaceOf(end.run());
		}
	}

	private void giveBackThePlaceOf(String run) {
		places.giveBack(run);
		signal.give();
	}

}
