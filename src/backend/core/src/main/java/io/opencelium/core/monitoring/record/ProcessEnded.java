package io.opencelium.core.monitoring.record;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;

final class ProcessEnded {

	private static final String CODE = "process-ended";

	static final RunError OF_THE_FULL_RUN = new RunError(CODE, "The process of OpenCelium ended during the run.");

	static final RunError DOWNTIME_TOO_LONG = new RunError("downtime-too-long",
			"The process of the run was away for longer than the longest downtime, so the run did not continue.");

	private ProcessEnded() {
	}

	/** The accepted errors come last, because the limit cuts the last errors. */
	static List<RunError> withEachOpenNode(List<RunError> errors, @Nullable Map<String, RunNode> nodes,
			List<RunError> acceptedErrors) {
		Stream<RunError> ofTheNodes = nodes == null ? Stream.empty()
				: nodes.entrySet()
					.stream()
					.filter(node -> node.getValue().isOpen())
					.map(node -> ofTheNode(node.getKey()));
		return Stream.of(errors.stream(), ofTheNodes, acceptedErrors.stream())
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
