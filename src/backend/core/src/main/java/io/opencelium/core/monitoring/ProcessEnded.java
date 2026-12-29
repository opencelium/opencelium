package io.opencelium.core.monitoring;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import io.opencelium.common.transport.RunEndReport;

final class ProcessEnded {

	private static final String CODE = "process-ended";

	static final RunError OF_THE_FULL_RUN = new RunError(CODE, "The process of OpenCelium ended during the run.");

	private ProcessEnded() {
	}

	/** The errors of the accepted failures come last, because the limit cuts the last errors. */
	static List<RunError> withEachOpenNode(List<RunError> errors, Map<String, RunNode> nodes,
			Set<String> acceptedFailures) {
		if (nodes == null) {
			return errors;
		}
		Stream<RunError> ofTheNodes = nodes.entrySet()
			.stream()
			.filter(node -> node.getValue().state() == NodeState.RUNNING)
			.map(node -> ofTheNode(node.getKey()));
		Predicate<RunError> isAccepted = error -> error.alias() != null && acceptedFailures.contains(error.alias());
		return Stream
			.of(errors.stream().filter(isAccepted.negate()), ofTheNodes, errors.stream().filter(isAccepted))
			.flatMap(Function.identity())
			.limit(RunEndReport.MAX_ERRORS)
			.toList();
	}

	/** An alias needs no escape in the path: it has only letters, digits, hyphens and low lines. */
	private static RunError ofTheNode(String alias) {
		return new RunError(CODE, "The process of OpenCelium ended before the node had a result. If the node sent a request,"
				+ " the external system possibly got it.", alias, "/draft/nodes/" + alias, List.of());
	}

}
