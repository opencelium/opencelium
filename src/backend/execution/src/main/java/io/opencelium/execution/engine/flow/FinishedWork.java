package io.opencelium.execution.engine.flow;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.ReportedError;

/// What an earlier process of the run ended, with its errors. `branches` has the branch of each ended IF, and `loops`
/// each LOOP that has its list and did not end.
public record FinishedWork(Set<NodeInRounds> nodes, Map<NodeInRounds, IfBranch> branches, List<ReportedError> errors,
		List<ReportedError> acceptedErrors, Map<NodeInRounds, OpenLoop> loops) {

	public FinishedWork {
		errors = List.copyOf(errors);
		acceptedErrors = List.copyOf(acceptedErrors);
	}

	static final FinishedWork NONE = new FinishedWork(Set.of(), Map.of(), List.of(), List.of(), Map.of());

	public record OpenLoop(LoopStart.Rounds rounds, Set<Integer> ended) {
	}

}
