package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.node.ConditionErrors;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.PlacedNumber;
import io.opencelium.execution.node.PlacedPart;
import io.opencelium.execution.node.PlacedScript;
import io.opencelium.execution.node.PlacedText;
import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.reference.ReaderRule;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.script.ScriptForm;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.script.WaitBudget;

/**
 * Examines the workflow of 1 run, 1 node after the other, and collects its mistakes. The examination ends at the last
 * permitted error, because the read of a very large workflow needs much time.
 * <p>
 * In a node, the texts and the scripts come first, for each node type in the same way. The fields of a request come after
 * them, and an incorrect text or a script hides no error of them.
 * <p>
 * The script engine can have the codes of many other runs before the ones of this run. So the examination waits for it only
 * until the latest start time of the run, and it then ends without a result: a run that cannot start any more must not keep
 * the memory of its job message, and it must not use the script engine.
 */
final class WorkflowExamination {

	/** The most errors of 1 run. */
	private static final int MAX_ERRORS = RunEndReport.MAX_ERRORS;

	/** The JSON Pointer of the time zone in the body of a workflow. */
	private static final String TIME_ZONE_PATH = "/settings/timeZone";

	private final NodeAction nodes;

	/** Empty when the host application has no script engine. */
	private final Optional<ScriptRunner> scripts;

	private final ReaderRule readerRule;

	private final NodeInputs inputs;

	private final List<ReportedError> errors = new ArrayList<>();

	private final Pauses pauses = new Pauses();

	private final Clock clock;

	private final Instant startBefore;

	/** {@code true} when the latest start time came before the script engine examined each code. */
	private boolean isTooLate;

	/** {@code true} after the error of all scripts together. */
	private boolean scriptsAreRefused;

	/** {@code true} after the first code above a limit of the run. */
	private boolean aCodeWasAboveALimit;

	private WorkflowExamination(NodeAction nodes, Optional<ScriptRunner> scripts, JobMessage message, Clock clock) {
		this.nodes = nodes;
		this.scripts = scripts;
		this.readerRule = ReaderRule.of(message.nodes().keySet(), message.order());
		this.inputs = new NodeInputs(message);
		this.clock = clock;
		this.startBefore = message.startBefore();
	}

	/**
	 * @param nodes   examines the fields of each request
	 * @param scripts prepares the code of each script for the run; empty when the host application has no script engine
	 * @param message the data of the run
	 * @param clock   the clock for the latest start time
	 * @return the errors of all scripts together, and then the errors in the order of the nodes in the workflow,
	 *         {@value #MAX_ERRORS} or less together; nothing when the latest start time came before the script engine
	 *         examined each code
	 */
	static Optional<List<ReportedError>> errorsOf(NodeAction nodes, Optional<ScriptRunner> scripts, JobMessage message,
			Clock clock) {
		WorkflowExamination examination = new WorkflowExamination(nodes, scripts, message, clock);
		List<WorkflowNode> workflow = WorkflowNode.allIn(message);
		boolean isUnknownTimeZone = RunTimeZone.of(message).isEmpty();
		if ((isUnknownTimeZone || scripts.isEmpty()) && examination.hasAScript(workflow)) {
			if (isUnknownTimeZone) {
				examination.add(new ReportedError(null, TIME_ZONE_PATH, MistakeCode.UNKNOWN_TIME_ZONE.text(), null,
						MistakeCode.UNKNOWN_TIME_ZONE.message()));
			}
			if (scripts.isEmpty()) {
				examination.refuseTheScripts();
			}
		}
		for (WorkflowNode node : workflow) {
			if (examination.isComplete()) {
				break;
			}
			examination.examineNode(node);
			examination.pauses.letOtherRunsWork();
		}
		return examination.isTooLate ? Optional.empty() : Optional.of(examination.errors);
	}

	/**
	 * Without a script engine or without a known time zone, the first script fails the run. The look for it comes before the
	 * examination of the nodes, so that many other mistakes do not end the examination before this script.
	 */
	private boolean hasAScript(List<WorkflowNode> workflow) {
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.SCRIPT || ScriptForm.isIn(node.fields())) {
				return true;
			}
			pauses.letOtherRunsWork();
		}
		return false;
	}

	/**
	 * Adds 1 error for all scripts of the run, because it is the same for each script. The examination still has space for an
	 * error when it calls this. The error becomes the first one, so that the errors after it do not hide it.
	 */
	private void refuseTheScripts() {
		if (!scriptsAreRefused) {
			scriptsAreRefused = true;
			errors.addFirst(new ReportedError(null, null, MistakeCode.SCRIPT_NOT_SUPPORTED.text(), null,
					MistakeCode.SCRIPT_NOT_SUPPORTED.message()));
		}
	}

	private void examineNode(WorkflowNode node) {
		NodeType type = node.type();
		// An onError that no save accepts is a defect. This read then fails the run, for a node of each type.
		node.onError();
		examineParts(node, PlacedText.allIn(type, node.path(), node.fields()), false);
		if (isComplete()) {
			return;
		}
		switch (type) {
			case OPERATION, REQUEST -> nodes.errorsOf(inputs.of(node)).forEach(error -> add(PartErrors.of(error)));
			case LOOP -> add(PartErrors.of(node.alias(), node.path(), MistakeCode.LOOP_NOT_SUPPORTED, null));
			case SCRIPT, IF, PARALLEL -> {
			}
		}
	}

	/** @param inAScript {@code true} for the parts of the inputs of a script */
	private void examineParts(WorkflowNode node, List<PlacedPart> parts, boolean inAScript) {
		for (PlacedPart part : parts) {
			if (isComplete()) {
				return;
			}
			switch (part) {
				case PlacedText text -> examineText(node, text, inAScript);
				case PlacedScript script -> examineScript(node, script);
				case PlacedNumber number when inAScript ->
					add(PartErrors.of(node.alias(), number.path(), MistakeCode.NUMBER_IN_SCRIPT, null));
				case PlacedNumber _ -> {
					// The action of the node examines the numbers of a request, and a JSON body can have each number.
				}
			}
			pauses.letOtherRunsWork();
		}
	}

	/**
	 * Examines the inputs, and then the code. The engine cannot run the script of the items of a LOOP, so such a script
	 * without a mistake is refused.
	 */
	private void examineScript(WorkflowNode node, PlacedScript script) {
		int earlierErrors = errors.size();
		examineParts(node, script.inputs(), true);
		if (scripts.isEmpty() || aCodeWasAboveALimit || isComplete()) {
			return;
		}
		Instant now = clock.instant();
		if (!now.isBefore(startBefore)) {
			isTooLate = true;
			return;
		}
		WaitBudget untilTheLatestStart = new WaitBudget(Duration.between(now, startBefore));
		switch (scripts.get().prepare(script.code(), script.inputNames(), untilTheLatestStart)) {
			case ScriptPreparation.Prepared _ -> {
				if (!canRunTheScriptsOf(node.type()) && errors.size() == earlierErrors) {
					refuseTheScripts();
				}
			}
			case ScriptPreparation.Incorrect(Integer line) ->
				add(PartErrors.ofCode(node.alias(), script.codePath(), MistakeCode.SCRIPT_SYNTAX, line));
			case ScriptPreparation.AboveLimit _ -> {
				add(PartErrors.ofCode(node.alias(), script.codePath(), MistakeCode.SCRIPT_OUTSIDE_LIMITS, null));
				aCodeWasAboveALimit = true;
			}
			case ScriptPreparation.NoFreeThread _ -> isTooLate = true;
		}
	}

	private static boolean canRunTheScriptsOf(NodeType type) {
		return switch (type) {
			case SCRIPT, OPERATION, REQUEST, IF -> true;
			case LOOP, PARALLEL -> false;
		};
	}

	/**
	 * Refuses a secret global variable in an input of a script and in the condition of an IF. The action of a node finds a
	 * secret in the other fields of a request, and a LOOP fails the run in each case.
	 */
	private void examineText(WorkflowNode node, PlacedText text, boolean inAScript) {
		if (!text.isExpression()) {
			examineReferences(node.alias(), text, text.text());
			if (inAScript && namesASecret(text.text())) {
				add(PartErrors.of(node.alias(), text.path(), MistakeCode.SECRET_IN_SCRIPT, null));
			}
			return;
		}
		switch (ExpressionReader.read(text.text())) {
			case ExpressionResult.Incorrect(ExpressionError error, int position) ->
				add(PartErrors.of(node.alias(), text.path(), MistakeCode.of(error), position));
			case ExpressionResult.Correct(Expression tree) -> {
				examineReferences(node.alias(), text, referencesOf(tree, text.text()));
				if (inAScript) {
					positionOfASecret(text, tree).ifPresent(position -> add(
							PartErrors.of(node.alias(), text.path(), MistakeCode.SECRET_IN_SCRIPT, position)));
				}
				else if (node.type() == NodeType.IF) {
					positionOfASecret(text, tree).ifPresent(position -> add(
							PartErrors.of(ConditionErrors.withASecret(node.alias(), text.path(), position))));
				}
			}
		}
	}

	/** @param references the text itself, or only the references of an expression */
	private void examineReferences(String reader, PlacedText text, String references) {
		codesOf(reader, references).forEach(code -> add(PartErrors.of(reader, text.path(), code, null)));
	}

	/** @return the index of the first reference to a secret, also of one that the calculation possibly does not read */
	private Optional<Integer> positionOfASecret(PlacedText expression, Expression tree) {
		for (Expression part : tree.parts()) {
			if (part instanceof Expression.Reference(int start, int end)
					&& namesASecret(expression.text().substring(start, end))) {
				return Optional.of(start);
			}
		}
		return Optional.empty();
	}

	/** @param text a text with references, which can have a wrong form */
	private boolean namesASecret(String text) {
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			if (part instanceof WorkflowReference.Found(WorkflowReference.GlobalParam variable)
					&& inputs.isSecret(variable.name())) {
				return true;
			}
		}
		return false;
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

	private void add(ReportedError error) {
		if (!isComplete()) {
			errors.add(error);
		}
	}

	/** @return {@code true} when a further look at the workflow changes nothing in the result */
	private boolean isComplete() {
		return isTooLate || errors.size() == MAX_ERRORS;
	}

}
