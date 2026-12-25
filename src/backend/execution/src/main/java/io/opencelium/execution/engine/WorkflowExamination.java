package io.opencelium.execution.engine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeError;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.node.PlacedText;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.ReaderRule;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * Examines the workflow of 1 run, 1 node after the other, and collects its mistakes. The examination ends at the last
 * permitted error, because the read of a very large workflow needs much time.
 * <p>
 * The texts of each node come first, for each node type in the same way. The fields of a request come after them, and an
 * incorrect text hides no error of them.
 */
final class WorkflowExamination {

	/** The most errors of 1 run. */
	private static final int MAX_ERRORS = 100;

	/**
	 * The most characters of the path of an error. A few long names can be around many small mistakes, and the path and the
	 * message of each error repeat these names. With this limit, all errors of a run have space in 1 document of the
	 * database, together with the nodes of the largest workflow.
	 */
	private static final int MAX_PATH_CHARACTERS = 5_000;

	private static final String ERROR_WITH_A_LONG_PATH = "The path of the incorrect part has more than "
			+ MAX_PATH_CHARACTERS + " characters, so this error names only the node. Use shorter names in the node, and"
			+ " start the workflow again to see the part.";

	private static final String TYPE = "type";

	private static final long NANOS_BETWEEN_PAUSES = Duration.ofMillis(1).toNanos();

	/** The shortest time for which a thread gives its processor away. */
	private static final long NANOS_OF_A_PARK = 1;

	private final NodeAction nodes;

	private final JobMessage message;

	private final ReaderRule readerRule;

	private final PathLimits pathLimits;

	private final CalculationLimits calculationLimits;

	private final List<ReportedError> errors = new ArrayList<>();

	private long nanosAtLastPause = System.nanoTime();

	private WorkflowExamination(NodeAction nodes, JobMessage message) {
		this.nodes = nodes;
		this.message = message;
		this.readerRule = ReaderRule.of(message.nodes().keySet(), message.order());
		RunLimits limits = message.limits();
		this.pathLimits = new PathLimits(limits.maxResponseSizeMb(), limits.maxPathSeconds(), limits.maxPathMemoryMb());
		this.calculationLimits = new CalculationLimits(limits.maxExpressionMemoryMb(), limits.maxExpressionSeconds());
	}

	/**
	 * @param nodes   examines the fields of each request
	 * @param message the data of the run
	 * @return the errors in the order of the nodes in the workflow, {@value #MAX_ERRORS} or less
	 */
	static List<ReportedError> errorsOf(NodeAction nodes, JobMessage message) {
		WorkflowExamination examination = new WorkflowExamination(nodes, message);
		for (Map.Entry<String, Object> node : message.nodes().entrySet()) {
			if (examination.isComplete()) {
				break;
			}
			examination.examineNode(node.getKey(), node.getValue());
			examination.letOtherRunsWork();
		}
		return examination.errors;
	}

	@SuppressWarnings("unchecked")
	private void examineNode(String alias, Object value) {
		Map<String, ?> node = (Map<String, ?>) value;
		String path = pathOf(alias);
		NodeType type = NodeType.of((String) node.get(TYPE))
			.orElseThrow(() -> new IllegalStateException("The node " + alias + " has an unknown node type."));
		for (PlacedText text : PlacedText.allIn(type, path, node)) {
			if (isComplete()) {
				return;
			}
			examineText(alias, text);
			letOtherRunsWork();
		}
		switch (type) {
			// The engine does not use the global variables of the run yet, so none of them is secret here.
			case REQUEST -> nodes.errorsOf(new NodeInput(alias, path, node, pathLimits, calculationLimits, Map.of()))
				.forEach(this::add);
			case LOOP -> add(alias, path, MistakeCode.LOOP_NOT_SUPPORTED, null);
			// The fixed fields of an operation need the data of its connector, which the engine does not use yet.
			case OPERATION, SCRIPT, IF, PARALLEL -> {
			}
		}
	}

	private void examineText(String reader, PlacedText text) {
		String references = text.text();
		if (text.isExpression()) {
			switch (ExpressionReader.read(text.text())) {
				case ExpressionResult.Incorrect(ExpressionError error, int position) -> {
					add(reader, text.path(), MistakeCode.of(error), position);
					return;
				}
				case ExpressionResult.Correct(Expression tree) -> references = referencesOf(tree, text.text());
			}
		}
		codesOf(reader, references).forEach(code -> add(reader, text.path(), code, null));
	}

	/** @return only the references outside a quoted text, each one directly after the one before it */
	private static String referencesOf(Expression tree, String text) {
		return tree.parts()
			.stream()
			.filter(Expression.Reference.class::isInstance)
			.map(Expression.Reference.class::cast)
			.map(reference -> text.substring(reference.start(), reference.end()))
			.collect(Collectors.joining());
	}

	/**
	 * Gives each code 1 time, because the path of an error names the text and not the reference. The first wrong form ends
	 * the read: a path with a wrong form needs much time, and a text can have very many of them.
	 */
	private Set<MistakeCode> codesOf(String reader, String text) {
		Set<MistakeCode> codes = EnumSet.noneOf(MistakeCode.class);
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case WorkflowReference.Text _ -> {
				}
				case WorkflowReference.Found(WorkflowReference reference) ->
					readerRule.examine(reader, reference).forEach(error -> codes.add(MistakeCode.of(error)));
				case WorkflowReference.Incorrect _ -> {
					codes.add(MistakeCode.INVALID_REFERENCE);
					return codes;
				}
			}
		}
		return codes;
	}

	private void add(NodeError error) {
		add(error.alias(), error.path(), error.code().text(), error.position(), error.message());
	}

	private void add(String alias, String path, MistakeCode code, Integer position) {
		add(alias, path, code.text(), position, code.message());
	}

	private void add(String alias, String path, String code, Integer position, String message) {
		if (isComplete()) {
			return;
		}
		errors.add(path.length() > MAX_PATH_CHARACTERS
				? new ReportedError(alias, pathOf(alias), code, null, ERROR_WITH_A_LONG_PATH)
				: new ReportedError(alias, path, code, position, message));
	}

	private boolean isComplete() {
		return errors.size() == MAX_ERRORS;
	}

	/** An alias has only letters, digits, hyphens and low lines, so it needs no escape in a JSON Pointer. */
	private static String pathOf(String alias) {
		return "/draft/nodes/" + alias;
	}

	/**
	 * Java takes no processor away from a virtual thread. So the thread of this run pauses after each millisecond of work,
	 * and the threads of the other runs get the processor. A pause has 2 parts, because each part alone lets some threads
	 * wait until the end of the work: a yield alone gives other threads no processor of 1 long work, and with a park alone,
	 * a new thread does not start when there is more long work than processors.
	 */
	private void letOtherRunsWork() {
		if (System.nanoTime() - nanosAtLastPause >= NANOS_BETWEEN_PAUSES) {
			LockSupport.parkNanos(NANOS_OF_A_PARK);
			Thread.yield();
			nanosAtLastPause = System.nanoTime();
		}
	}

}
