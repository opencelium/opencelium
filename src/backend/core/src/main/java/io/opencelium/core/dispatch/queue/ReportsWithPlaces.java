package io.opencelium.core.dispatch.queue;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

final class ReportsWithPlaces implements RunReports {

	private final RunReports runRecords;

	private final RunPlaces places;

	private final QueueSignal signal;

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
	public void runStarted(String run, List<String> nodes, @Nullable Instant at) {
		runRecords.runStarted(run, nodes, at);
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds, @Nullable Instant at) {
		runRecords.nodeStarted(run, alias, rounds, at);
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
		runRecords.loopHasRounds(run, loop, rounds, number);
	}

	@Override
	public void roundEnded(String run, String loop, CurrentRounds rounds) {
		runRecords.roundEnded(run, loop, rounds);
	}

	@Override
	public void nodeEnded(NodeEndReport end, @Nullable Instant at) {
		runRecords.nodeEnded(end, at);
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

	/**
	 * Also after a failure of the run records: a lost place comes back only with a restart of core. The transport must
	 * not change the bytes of core: the engine gives no report for bytes that name no run, and no signature proves the
	 * run ID of a refused job message.
	 */
	private void giveBackThePlaceOf(String run) {
		places.giveBack(run);
		signal.give();
	}

}
