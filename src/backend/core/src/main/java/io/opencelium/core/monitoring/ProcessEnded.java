package io.opencelium.core.monitoring;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import io.opencelium.common.transport.RunEndReport;

/**
 * The errors of a run whose process ended. The engine knows the reason of the full run, but only the run record knows which
 * nodes were open. Nobody knows if the external system did the work of such a node, so each of them gets an error.
 */
final class ProcessEnded {

	private static final String CODE = "process-ended";

	/** The reason of a run whose process ended without a report of the end. */
	static final RunError OF_THE_FULL_RUN = new RunError(CODE, "The process of OpenCelium ended during the run.");

	private ProcessEnded() {
	}

	/**
	 * Adds the error of each node that is open at the end of the process.
	 *
	 * @param errors           the errors of the run until now
	 * @param nodes            each node of the run by its alias, with the state directly before the end; {@code null} for a
	 *                         run without nodes
	 * @param acceptedFailures the alias of each node whose failure does not stop the run
	 * @return the errors until now, then the new ones, and last the errors of the accepted failures, up to the most errors of
	 *         a run
	 */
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

	/**
	 * The run record does not know the type of a node, and a script node or an IF sends no request. An alias has only
	 * letters, digits, hyphens and low lines, so it needs no escape in the path.
	 */
	private static RunError ofTheNode(String alias) {
		return new RunError(CODE, "The process of OpenCelium ended before the node had a result. If the node sent a request,"
				+ " the external system possibly got it.", alias, "/draft/nodes/" + alias, List.of());
	}

}
