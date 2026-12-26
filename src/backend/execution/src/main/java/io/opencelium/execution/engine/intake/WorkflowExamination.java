package io.opencelium.execution.engine.intake;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.engine.shared.Pauses;
import io.opencelium.execution.node.ConditionErrors;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.PlacedText;
import io.opencelium.execution.ocel.Expression;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.ExpressionResult;
import io.opencelium.execution.reference.ReaderRule;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.script.ScriptForm;

/**
 * Examines the workflow of 1 run, 1 node after the other, and collects its mistakes. The examination ends at the last
 * permitted error, because the read of a very large workflow needs much time.
 * <p>
 * The look for a script comes before the examination of the nodes. In a node, the texts come first, for each node type in
 * the same way. The fields of a request come after them, and an incorrect text or a script hides no error of them.
 */
final class WorkflowExamination {

	/** The most errors of 1 run. */
	private static final int MAX_ERRORS = RunEndReport.MAX_ERRORS;

	private final NodeAction nodes;

	private final ReaderRule readerRule;

	private final NodeInputs inputs;

	private final List<ReportedError> errors = new ArrayList<>();

	private final Pauses pauses = new Pauses();

	private WorkflowExamination(NodeAction nodes, JobMessage message) {
		this.nodes = nodes;
		this.readerRule = ReaderRule.of(message.nodes().keySet(), message.order());
		this.inputs = new NodeInputs(message);
	}

	/**
	 * @param nodes   examines the fields of each request
	 * @param message the data of the run
	 * @return the error of the scripts, and then the errors in the order of the nodes in the workflow, {@value #MAX_ERRORS}
	 *         or less together
	 */
	static List<ReportedError> errorsOf(NodeAction nodes, JobMessage message) {
		WorkflowExamination examination = new WorkflowExamination(nodes, message);
		List<WorkflowNode> workflow = WorkflowNode.allIn(message);
		examination.refuseScripts(workflow);
		for (WorkflowNode node : workflow) {
			if (examination.isComplete()) {
				break;
			}
			examination.examineNode(node);
			examination.pauses.letOtherRunsWork();
		}
		return examination.errors;
	}

	/**
	 * The engine cannot run a script, so the first one fails the run. The error is for the full run, because it is the same
	 * for each script. It is the first error, so that many other mistakes do not hide it.
	 */
	private void refuseScripts(List<WorkflowNode> workflow) {
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.SCRIPT || ScriptForm.isIn(node.fields())) {
				add(new ReportedError(null, null, MistakeCode.SCRIPT_NOT_SUPPORTED.text(), null,
						MistakeCode.SCRIPT_NOT_SUPPORTED.message()));
				return;
			}
			pauses.letOtherRunsWork();
		}
	}

	private void examineNode(WorkflowNode node) {
		NodeType type = node.type();
		for (PlacedText text : PlacedText.allIn(type, node.path(), node.fields())) {
			if (isComplete()) {
				return;
			}
			examineText(node, text);
			pauses.letOtherRunsWork();
		}
		switch (type) {
			case OPERATION, REQUEST -> nodes.errorsOf(inputs.of(node)).forEach(error -> add(PartErrors.of(error)));
			case LOOP -> add(PartErrors.of(node.alias(), node.path(), MistakeCode.LOOP_NOT_SUPPORTED, null));
			case SCRIPT, IF, PARALLEL -> {
			}
		}
	}

	private void examineText(WorkflowNode node, PlacedText text) {
		if (!text.isExpression()) {
			examineReferences(node.alias(), text, text.text());
			return;
		}
		switch (ExpressionReader.read(text.text())) {
			case ExpressionResult.Incorrect(ExpressionError error, int position) ->
				add(PartErrors.of(node.alias(), text.path(), MistakeCode.of(error), position));
			case ExpressionResult.Correct(Expression tree) -> {
				examineReferences(node.alias(), text, referencesOf(tree, text.text()));
				if (node.type() == NodeType.IF) {
					refuseASecretIn(node.alias(), text, tree);
				}
			}
		}
	}

	/** @param references the text itself, or only the references of an expression */
	private void examineReferences(String reader, PlacedText text, String references) {
		codesOf(reader, references).forEach(code -> add(PartErrors.of(reader, text.path(), code, null)));
	}

	/**
	 * Refuses a secret global variable in the condition of an IF, also one that the calculation possibly does not read. The
	 * error names the first reference to one. The action of a node finds a secret in the fields of a request, and a LOOP
	 * fails the run in each case.
	 */
	private void refuseASecretIn(String alias, PlacedText condition, Expression tree) {
		for (Expression part : tree.parts()) {
			if (part instanceof Expression.Reference(int start, int end)
					&& isASecret(condition.text().substring(start, end))) {
				add(PartErrors.of(ConditionErrors.withASecret(alias, condition.path(), start)));
				return;
			}
		}
	}

	/** @param reference the text of 1 reference with its 2 braces, which can have a wrong form */
	private boolean isASecret(String reference) {
		return WorkflowReference.readText(reference).iterator().next() instanceof WorkflowReference.Found(
				WorkflowReference.GlobalParam variable) && inputs.isSecret(variable.name());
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

	private boolean isComplete() {
		return errors.size() == MAX_ERRORS;
	}

}
