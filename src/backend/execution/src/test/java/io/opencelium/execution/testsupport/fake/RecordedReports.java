package io.opencelium.execution.testsupport.fake;

import java.util.ArrayList;
import java.util.List;

import io.opencelium.common.transport.RunReports;

/** Records the reports of the engine. */
public final class RecordedReports implements RunReports {

	private final List<String> refused = new ArrayList<>();

	@Override
	public void jobMessageRefused(String run) {
		refused.add(run);
	}

	/** @return the run ID of each refused job message, in the order of the reports */
	public List<String> refused() {
		return List.copyOf(refused);
	}

}
