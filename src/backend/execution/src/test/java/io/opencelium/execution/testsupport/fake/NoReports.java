package io.opencelium.execution.testsupport.fake;

import java.util.List;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

/// Keeps nothing, so a run can have very many reports. A test can replace 1 report with a failure.
public class NoReports implements RunReports {

	@Override
	public void jobMessageRefused(String run) {
	}

	@Override
	public void runStarted(String run, List<String> nodes) {
	}

	public void nodeStarted(String run, String alias) {
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds) {
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
	}

	@Override
	public void roundEnded(String run, String loop, CurrentRounds rounds) {
	}

	@Override
	public void nodeEnded(NodeEndReport end) {
	}

	@Override
	public void runEnded(RunEndReport end) {
	}

}
