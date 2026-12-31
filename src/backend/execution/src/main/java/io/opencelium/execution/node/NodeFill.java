package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.script.ScriptRunner;

final class NodeFill {

	private final NodeFields fields;

	private final RunFill run;

	private final NodeErrors errors;

	private final NodeTexts texts;

	private NodeFill(String alias, String path, List<Integer> round, NodeFields fields, RunFill run) {
		this.fields = fields;
		this.run = run;
		this.errors = new NodeErrors(alias, path, round);
		this.texts = NodeTexts.ofAFill(fields.placeholders(), run, errors);
	}

	private static NodeFill beforeTheSend(PreparedNode node, NodeFields fields, CalculationLimits limits,
			List<Integer> round, RunValues values, Calculation calculation, Optional<ScriptRunner> scripts) {
		return new NodeFill(node.alias(), node.path(), round, fields, new RunFill(node.alias(), values, calculation,
				limits, Set.of(), scripts.map(runner -> new FieldScripts(runner, calculation, limits))));
	}

	static NodeFillResult of(PreparedNode node, List<Integer> round, RunValues values, Calculation calculation,
			Optional<ScriptRunner> scripts) {
		return switch (node) {
			case PreparedRequestNode fixed -> new FilledRequestNode(fixed.alias(), fixed.path(), round, fixed.request(),
					fixed.filledRequest(), fixed.limits(), fixed.hasOwnTimeLimit(), fixed.retry());
			case OpenRequestNode open -> {
				NodeFill fill = beforeTheSend(open, withoutTheList(open.fields(), open.split()), open.calculationLimits(),
						round, values, calculation, scripts);
				yield fill.withTheErrorsOfTheScripts(() -> fill.requestNode(open, round, values));
			}
			case PreparedOperationNode operation -> {
				NodeFill fill = beforeTheSend(operation, withoutTheList(operation.fields(), operation.split()),
						operation.calculationLimits(), round, values, calculation, scripts);
				yield fill.withTheErrorsOfTheScripts(() -> fill.operationNode(operation, round));
			}
		};
	}

	/** The list stays apart from the fields, so that nobody writes the text of the full list. */
	private static NodeFields withoutTheList(NodeFields fields, @Nullable ListSplit split) {
		return split == null ? fields : fields.withBody(split.bodyWith(fields.body(), List.of()));
	}

	private NodeFillResult withTheErrorsOfTheScripts(Supplier<NodeFillResult> examination) {
		try {
			return examination.get();
		}
		catch (CancellationException ended) {
			// For example at the stop of the run. A script of the node possibly has an error already, and the node is
			// then incorrect in any case. So this error must not get lost.
			List<NodeError> ofTheScripts = run.errorsOfTheScripts();
			if (ofTheScripts.isEmpty()) {
				throw ended;
			}
			errors.addAll(ofTheScripts);
			return new IncorrectNode(errors.list());
		}
	}

	/**
	 * Only for a node that {@link #of} gave: its URL has an accepted address of each secret, and this method asks for
	 * the secrets in any case. The result holds them, so the caller must send the request directly after this.
	 */
	static NodeFillResult atTheSend(UnwrittenRequestNode node, Calculation calculation) {
		NodeFields fields = node.fields();
		RunFill run = new RunFill(node.alias(), node.values(), calculation, node.calculationLimits(),
				fields.secretVariables().keySet());
		NodeFill fill = new NodeFill(node.alias(), node.path(), node.round(), fields, run);
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, fill.texts, fill.errors);
		if (!fill.errors.isEmpty()) {
			return new IncorrectNode(fill.errors.list());
		}
		return new FilledRequestNode(node.alias(), node.path(), node.round(), request.orElseThrow(),
				node.filledRequest(), node.limits(), node.hasOwnTimeLimit(), node.retry());
	}

	private NodeFillResult requestNode(OpenRequestNode node, List<Integer> round, RunValues values) {
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, texts, errors);
		Optional<DividedList> list = dividedList(node.split(), node.fields());
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		if (list.isPresent() || !fields.secretVariables().isEmpty()) {
			NodeFields filled = NodeUrl.filled(fields, texts).filledWith(texts);
			return inParts(new UnwrittenRequestNode(node.alias(), node.path(), round, filled, filled.filledRequest(texts),
					node.limits(), node.hasOwnTimeLimit(), node.retry(), values, node.calculationLimits()), list);
		}
		return new FilledRequestNode(node.alias(), node.path(), round, request.orElseThrow(), filledRequest(),
				node.limits(), node.hasOwnTimeLimit(), node.retry());
	}

	private NodeFillResult operationNode(PreparedOperationNode node, List<Integer> round) {
		OperationExamination examination = OperationExamination.of(fields, node.connector(), texts, errors);
		Optional<DividedList> list = dividedList(node.split(), node.fields());
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return inParts(new FilledOperationNode(node.alias(), node.path(), round,
				examination.fields().filledWith(texts), examination.itemNames(), examination.address().orElseThrow(),
				filledRequest(), node.connector(), node.limits(), node.maxPages(), node.timeLimit(), node.retry()), list);
	}

	/**
	 * Gives nothing for a node without {@code split}. The list has its errors before the first request, also the one of
	 * an element that cannot be written.
	 */
	private Optional<DividedList> dividedList(@Nullable ListSplit split, NodeFields ofTheNode) {
		if (split == null) {
			return Optional.empty();
		}
		List<?> elements = switch (texts.givenInJson(split.valueIn(ofTheNode.body()))) {
			case null -> List.of();
			case RunValue(List<?> ofTheRun) -> ofTheRun;
			case RunValue(Object json) when json == null -> List.of();
			// The value has its error already.
			case OpenValue _ -> null;
			default -> {
				errors.noListToDivide(split.field());
				yield null;
			}
		};
		if (elements == null) {
			return Optional.empty();
		}
		Optional<DividedList> list = DividedList.of(split, elements);
		if (list.isEmpty()) {
			errors.tooManyLevels();
		}
		return list;
	}

	/** The fields of {@code node} are the filled ones, with an empty list at the place of the list. */
	private NodeFillResult inParts(DivisibleNode node, Optional<DividedList> list) {
		if (list.isEmpty()) {
			return node;
		}
		// The size counts each placeholder with its text in the node, because only the send has its value.
		OptionalLong emptyBody = RunJson.utf8BytesOf(
				RunValue.jsonOf(node.fields().body(), node.fields().placeholders()::withoutEscapes));
		if (emptyBody.isEmpty()) {
			errors.tooManyLevels();
			return new IncorrectNode(errors.list());
		}
		return new FilledDividedNode(node, list.get(), list.get().parts(emptyBody.getAsLong()));
	}

	/** The later nodes read the values of the workflow, without the start value of the invoker. */
	private FilledRequest filledRequest() {
		return fields.filledWith(texts).filledRequest(texts);
	}

}
