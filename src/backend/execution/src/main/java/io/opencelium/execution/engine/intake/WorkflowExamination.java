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
import io.opencelium.execution.node.BlockErrors;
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

final class WorkflowExamination {

	private static final int MAX_ERRORS = RunEndReport.MAX_ERRORS;

	private static final String TIME_ZONE_PATH = "/settings/timeZone";

	private final NodeAction nodes;

	private final Optional<ScriptRunner> scripts;

	private final ReaderRule readerRule;

	private final NodeInputs inputs;

	private final List<ReportedError> errors = new ArrayList<>();

	private final Pauses pauses = new Pauses();

	private final Clock clock;

	private final Instant startBefore;

	private boolean isTooLate;

	private boolean scriptsAreRefused;

	private boolean aCodeWasAboveALimit;

	private WorkflowExamination(NodeAction nodes, Optional<ScriptRunner> scripts, JobMessage message, Clock clock) {
		this.nodes = nodes;
		this.scripts = scripts;
		this.readerRule = ReaderRule.of(message.nodes().keySet(), message.order());
		this.inputs = new NodeInputs(message);
		this.clock = clock;
		this.startBefore = message.startBefore();
	}

	static Optional<List<ReportedError>> errorsOf(NodeAction nodes, Optional<ScriptRunner> scripts, JobMessage message,
			Clock clock) {
		WorkflowExamination examination = new WorkflowExamination(nodes, scripts, message, clock);
		List<WorkflowNode> workflow = WorkflowNode.allIn(message);
		boolean isUnknownTimeZone = RunTimeZone.of(message).isEmpty();
		// Before the nodes, so that many other mistakes do not end the examination before the error of the scripts.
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

	private boolean hasAScript(List<WorkflowNode> workflow) {
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.SCRIPT || ScriptForm.isIn(node.fields())) {
				return true;
			}
			pauses.letOtherRunsWork();
		}
		return false;
	}

	private void refuseTheScripts() {
		if (!scriptsAreRefused) {
			scriptsAreRefused = true;
			// The first error, so that the errors of the nodes do not hide it.
			errors.addFirst(new ReportedError(null, null, MistakeCode.SCRIPT_NOT_SUPPORTED.text(), null,
					MistakeCode.SCRIPT_NOT_SUPPORTED.message()));
		}
	}

	private void examineNode(WorkflowNode node) {
		NodeType type = node.type();
		// Only for their exceptions: a value that no save accepts is a defect and must fail the run.
		node.onError();
		node.concurrency();
		examineParts(node, PlacedText.allIn(type, node.path(), node.fields()), false);
		if (isComplete()) {
			return;
		}
		switch (type) {
			case OPERATION, REQUEST -> nodes.errorsOf(inputs.of(node)).forEach(error -> add(PartErrors.of(error)));
			case SCRIPT, IF, LOOP, PARALLEL -> {
			}
		}
	}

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
		// Not longer: a run that cannot start any more must not keep the memory of its job message and must not use the
		// script engine.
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
				// The script engine gets no more codes of the run, because each of them could need the full time too.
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
				else {
					examineSecrets(node, text, tree);
				}
			}
		}
	}

	private void examineSecrets(WorkflowNode node, PlacedText text, Expression tree) {
		switch (node.type()) {
			case IF -> positionOfASecret(text, tree).ifPresent(position -> add(
					PartErrors.of(BlockErrors.secretInACondition(node.alias(), text.path(), position))));
			case LOOP -> positionOfASecret(text, tree).ifPresent(position -> add(
					PartErrors.of(BlockErrors.secretInTheItems(node.alias(), text.path(), position))));
			case OPERATION, REQUEST, SCRIPT, PARALLEL -> {
				// The action of a node finds a secret in the fields of a request.
			}
		}
	}

	private void examineReferences(String reader, PlacedText text, String references) {
		codesOf(reader, references).forEach(code -> add(PartErrors.of(reader, text.path(), code, null)));
	}

	private Optional<Integer> positionOfASecret(PlacedText expression, Expression tree) {
		for (Expression part : tree.parts()) {
			if (part instanceof Expression.Reference(int start, int end)
					&& namesASecret(expression.text().substring(start, end))) {
				return Optional.of(start);
			}
		}
		return Optional.empty();
	}

	private boolean namesASecret(String text) {
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			if (part instanceof WorkflowReference.Found(WorkflowReference.GlobalParam variable)
					&& inputs.isSecret(variable.name())) {
				return true;
			}
		}
		return false;
	}

	private static String referencesOf(Expression tree, String text) {
		return tree.parts()
			.stream()
			.filter(Expression.Reference.class::isInstance)
			.map(Expression.Reference.class::cast)
			.map(reference -> text.substring(reference.start(), reference.end()))
			.collect(Collectors.joining());
	}

	private Set<MistakeCode> codesOf(String reader, String text) {
		Set<MistakeCode> codes = EnumSet.noneOf(MistakeCode.class);
		for (WorkflowReference.Part part : WorkflowReference.readText(text)) {
			switch (part) {
				case WorkflowReference.Text _ -> {
				}
				case WorkflowReference.Found(WorkflowReference reference) ->
					readerRule.examine(reader, reference).forEach(error -> codes.add(MistakeCode.of(error)));
				case WorkflowReference.Incorrect _ -> {
					// Ends the read: a path with a wrong form needs much time, and a text can have very many of them.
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

	private boolean isComplete() {
		return isTooLate || errors.size() == MAX_ERRORS;
	}

}
