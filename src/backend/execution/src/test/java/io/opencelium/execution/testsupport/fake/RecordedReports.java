package io.opencelium.execution.testsupport.fake;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

/** Records the reports of the engine. The end of a run can come on another thread than the one of the test. */
public final class RecordedReports implements RunReports {

	private final List<String> refused = new ArrayList<>();

	private final List<RunEndReport> ended = new CopyOnWriteArrayList<>();

	@Override
	public void jobMessageRefused(String run) {
		refused.add(run);
	}

	@Override
	public void runEnded(RunEndReport end) {
		ended.add(end);
	}

	/** @return the run ID of each refused job message, in the order of the reports */
	public List<String> refused() {
		return List.copyOf(refused);
	}

	/** @return the end of each run until now, in the order of the reports */
	public List<RunEndReport> ended() {
		return List.copyOf(ended);
	}

}
