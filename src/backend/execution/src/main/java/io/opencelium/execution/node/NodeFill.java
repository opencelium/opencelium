package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.ElementViews;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.script.ScriptRunner;

final class NodeFill {

	private final NodeFields fields;

	private final RunFill run;

	private final NodeErrors errors;

	private final NodeTexts texts;

	/** {@code null} for a node that keeps no calculated value. */
	private @Nullable CalculatedValues calculated;

	private NodeFill(String alias, String path, List<Integer> round, NodeFields fields, RunFill run) {
		this.fields = fields;
		this.run = run;
		this.errors = new NodeErrors(alias, path, round);
		this.texts = NodeTexts.ofAFill(fields.placeholders(), run, errors);
	}

	private static NodeFill beforeTheSend(PreparedNode node, NodeFields fields, CalculationLimits limits,
			List<Integer> round, RunValues values, Calculation calculation, Optional<ScriptRunner> scripts,
			@Nullable CalculatedValues calculated) {
		NodeFill fill = new NodeFill(node.alias(), node.path(), round, fields, new RunFill(node.alias(), values,
				calculation, limits, Set.of(), scripts.map(runner -> new FieldScripts(runner, calculation, limits))));
		if (calculated != null) {
			calculated.giveTo(fill.run);
			fill.calculated = calculated;
		}
		return fill;
	}

	/** {@code calculated} is {@code null} for a node that keeps no calculated value. */
	static NodeFillResult of(PreparedNode node, List<Integer> round, RunValues values, ElementValues elements,
			Calculation calculation, Optional<ScriptRunner> scripts, @Nullable CalculatedValues calculated) {
		return switch (node) {
			case PreparedRequestNode fixed -> new FilledRequestNode(fixed.alias(), fixed.path(), round, fixed.request(),
					fixed.filledRequest(), fixed.limits(), fixed.hasOwnTimeLimit(), fixed.retry());
			case OpenRequestNode open -> {
				NodeFill fill = beforeTheSend(open, withoutTheList(open.fields(), open.split()), open.calculationLimits(),
						round, values, calculation, scripts, calculated);
				yield fill.withTheErrorsOfTheScripts(() -> fill.requestNode(open, round, values, elements));
			}
			case PreparedOperationNode operation -> {
				NodeFill fill = beforeTheSend(operation, withoutTheList(operation.fields(), operation.split()),
						operation.calculationLimits(), round, values, calculation, scripts, calculated);
				yield fill.withTheErrorsOfTheScripts(() -> fill.operationNode(operation, round, elements));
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

	private NodeFillResult requestNode(OpenRequestNode node, List<Integer> round, RunValues values,
			ElementValues elements) {
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, texts, errors);
		Optional<DividedList> list = dividedList(node.split(), node.fields(), elements);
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

	private NodeFillResult operationNode(PreparedOperationNode node, List<Integer> round, ElementValues elements) {
		Object atTheList = node.split() == null ? null : node.split().valueIn(node.fields().body());
		OperationExamination examination = OperationExamination.of(fields, atTheList, node.connector(), texts, errors);
		Optional<DividedList> list = dividedList(node.split(), node.fields(), elements);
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
	private Optional<DividedList> dividedList(@Nullable ListSplit split, NodeFields ofTheNode, ElementValues elements) {
		if (split == null) {
			return Optional.empty();
		}
		Object atTheList = split.valueIn(ofTheNode.body());
		UnaryOperator<String> textsOfTheNode = null;
		List<?> list;
		if (atTheList instanceof List<?> form) {
			textsOfTheNode = fields.placeholders()::withoutEscapes;
			list = listOfTheElements(form.getFirst(), elements);
		}
		else {
			list = listOfTheRun(split, atTheList);
		}
		if (list == null) {
			return Optional.empty();
		}
		Optional<DividedList> divided = DividedList.of(split, list, textsOfTheNode);
		if (divided.isEmpty()) {
			errors.tooManyLevels();
		}
		return divided;
	}

	/** {@code null} when the value has an error. */
	private @Nullable List<?> listOfTheRun(ListSplit split, Object atTheList) {
		return switch (texts.givenInJson(atTheList)) {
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
	}

	/**
	 * The description of 1 element with the values of each element of the source list. An error has the number of its
	 * element, and no later element calculates a field with an error again. {@code null} after an error.
	 */
	private @Nullable List<?> listOfTheElements(Object form, ElementValues elements) {
		if (calculated != null) {
			Optional<List<?>> earlier = calculated.elementsOf(form);
			if (earlier.isPresent()) {
				return earlier.get();
			}
		}
		return switch (elements.views()) {
			case ElementViews.OfEachElement(List<RunValues> views) -> listOfTheViews(form, views);
			case ElementViews.WithoutAList(RunValues view, Predicate<WorkflowReference> unreadable) -> {
				examineWithoutElements(form, view, unreadable);
				yield errors.isEmpty() ? List.of() : null;
			}
		};
	}

	private @Nullable List<?> listOfTheViews(Object form, List<RunValues> views) {
		Set<OpenValue> incorrect = Collections.newSetFromMap(new IdentityHashMap<>());
		List<Object> list = new ArrayList<>(views.size());
		Pauses pauses = new Pauses();
		for (RunValues element : views) {
			if (Thread.currentThread().isInterrupted()) {
				throw new CancellationException("The thread was interrupted during the calculation of a list.");
			}
			NodeErrors ofTheElement = errors.ofTheElement(list.size());
			NodeTexts ofItsValues = NodeTexts.ofAFill(fields.placeholders(), run.ofTheElementForm(element),
					ofTheElement);
			Map<OpenValue, Object> givenToTheElement = new IdentityHashMap<>();
			list.add(JsonCopy.of(form, part -> {
				if (!(part instanceof OpenValue open) || incorrect.contains(open)) {
					return part;
				}
				Object given = ofItsValues.givenInJson(open);
				if (given == open) {
					incorrect.add(open);
				}
				givenToTheElement.put(open, given);
				return given;
			}));
			if (calculated != null) {
				calculated.element(form, givenToTheElement);
			}
			errors.addAll(ofTheElement.list());
			if (errors.areComplete()) {
				break;
			}
			pauses.letOtherRunsWork();
		}
		return errors.isEmpty() ? list : null;
	}

	/**
	 * Without a value of the source list, the description gives no element, but it can have errors. No script of it
	 * runs then, so only its inputs are examined.
	 */
	private void examineWithoutElements(Object form, RunValues view, Predicate<WorkflowReference> unreadable) {
		RunFill ofTheView = run.ofTheElementForm(view);
		NodeTexts ofItsValues = NodeTexts.ofAFill(fields.placeholders(), ofTheView, errors);
		for (OpenValue open : OpenValue.allIn(form)) {
			if (open instanceof OpenValue.OfScript script) {
				NodeErrors ofTheScript = errors.ofAScript();
				ScriptInputs.filled(script.inputs(), ofTheView.ofTheInputs(), ofTheScript);
				errors.addAll(ofTheScript.list());
			}
			else {
				ofItsValues.givenInJson(open);
			}
		}
		if (errors.isEmpty()) {
			examineTheExpressions(form, unreadable, ofItsValues);
		}
	}

	/**
	 * An expression can have its result without a question for a reference, and then no error shows the limit. Each
	 * other value asks for all of its references.
	 */
	private static void examineTheExpressions(Object form, Predicate<WorkflowReference> unreadable, NodeTexts texts) {
		for (OpenValue open : OpenValue.allIn(form)) {
			if (open instanceof OpenValue.OfScript script) {
				examineTheExpressions(script.inputs(), unreadable, texts);
			}
			else if (open instanceof OpenValue.OfExpression expression) {
				expression.references()
					.stream()
					.filter(unreadable)
					.findFirst()
					.ifPresent(reference -> texts.unaskedReference(expression, reference));
			}
		}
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
