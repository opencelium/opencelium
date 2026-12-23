package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import io.opencelium.common.workflow.Alias;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.reference.ReferencePath;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

/**
 * The rules of a workflow: the fields of its body, the fields of each node by the type of the node, the order of the
 * nodes, the request, the references and the connector of the nodes, and the limits of its draft. The examination names
 * each error of the body, so that 1 response gives all of them: an incorrect part hides no error of another part. The 1
 * exception is a draft with too many levels, which has only that error, because the other rules go through the levels
 * with recursion.
 * <p>
 * The rules read no data of another feature. The caller gives the connectors that the OpenCelium user can use as a
 * function, and its result takes part in the same examination, so the limits of the result apply to all errors and
 * warnings together. For a change, the caller also gives the nodes of the stored workflow, because the rule of the
 * connector is stricter for a new or changed node than for a node without a change.
 */
public final class WorkflowRules {

	/**
	 * The field of the body with the workflow key. It has no rule, because a read form has it too: only the check of a
	 * workflow uses it, for the stored workflow that it compares the nodes with.
	 */
	public static final String KEY = "key";

	/** The field of the body with the workflow name. */
	public static final String NAME = "name";

	/** The field of the body with the description. */
	public static final String DESCRIPTION = "description";

	/** The field of the body with the draft. */
	public static final String DRAFT = "draft";

	/** The field of the draft with the nodes by alias. */
	public static final String NODES = "nodes";

	/** The field of the draft with the entries of the order. */
	public static final String ORDER = "order";

	/** The field of the draft with the drawing data by alias. */
	public static final String LAYOUT = "layout";

	/** The largest number of characters of a workflow name; a character is a Unicode code point. */
	public static final int NAME_MAX_LENGTH = 100;

	private static final int DESCRIPTION_MAX_LENGTH = 1_000;

	private static final FieldTable DRAFT_FIELDS = FieldTable.of(
			necessary(NODES, ValueRules.object(WorkflowRules::nodes)),
			necessary(ORDER, ValueRules.list(OrderRules::examine)),
			optional(LAYOUT, ValueRules.object(DraftLimits::examine)));

	private WorkflowRules() {
	}

	/**
	 * Examines a workflow without an OpenCelium user, so each connector key passes. Only this package can call it, so
	 * that no endpoint skips the examination of the connectors by mistake.
	 *
	 * @param body the body of a workflow, which can break each rule
	 * @return the errors and the warnings of the workflow; no error when the workflow keeps the rules
	 */
	static CheckResult examine(WorkflowBody body) {
		return examine(body, UnaryOperator.identity());
	}

	/**
	 * Examines a new workflow for an OpenCelium user. Each of its nodes is new, so a node with a connector that the
	 * OpenCelium user cannot use is an error.
	 *
	 * @param body             the body of a workflow, which can break each rule
	 * @param usableConnectors gives the keys of a set of connector keys that the OpenCelium user can use. The
	 *                         examination calls it 1 time or less: never for a workflow without a readable connector
	 *                         key, and never when the result has no space for 1 more error.
	 * @return the errors and the warnings of the workflow; no error when the workflow keeps the rules
	 */
	public static CheckResult examine(WorkflowBody body, UnaryOperator<Set<String>> usableConnectors) {
		return examine(body, Map.of(), usableConnectors);
	}

	/**
	 * Examines a workflow for an OpenCelium user as {@link #examine(WorkflowBody, UnaryOperator)} does, and compares its
	 * nodes with the nodes of a stored workflow. A new or changed node with a connector that the OpenCelium user cannot
	 * use is an error. The same node without a change is a warning, because the access to a connector can change after
	 * the save, and that must not stop each later save of the workflow. A node has a change when a field other than
	 * {@code name} differs from the stored node with the same alias. 2 numbers with the same value are equal, also with
	 * different digits.
	 *
	 * @param body             the body of a workflow, which can break each rule
	 * @param storedNodes      the nodes of the stored workflow by alias, each as a JSON value
	 * @param usableConnectors as for {@link #examine(WorkflowBody, UnaryOperator)}
	 * @return the errors and the warnings of the workflow; no error when the workflow keeps the rules
	 */
	public static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes,
			UnaryOperator<Set<String>> usableConnectors) {
		Findings findings = new Findings();
		bodyFields(storedNodes, usableConnectors).examine(JsonPart.of(body), findings);
		return findings.toResult();
	}

	/**
	 * Examines a workflow for an OpenCelium user as {@link #examine(WorkflowBody, Map, UnaryOperator)} does, and also
	 * each reference to a global variable.
	 *
	 * @param body             the body of a workflow, which can break each rule
	 * @param storedNodes      the nodes of the stored workflow by alias, each as a JSON value; empty for a new workflow
	 * @param usableConnectors as for {@link #examine(WorkflowBody, UnaryOperator)}
	 * @param globalVariables  gives the facts of the names of a set of global variables for the OpenCelium user, each
	 *                         name with the paths of its references; the examination calls it 1 time or less
	 * @return the errors and the warnings of the workflow; no error when the workflow keeps the rules
	 */
	public static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes,
			UnaryOperator<Set<String>> usableConnectors,
			Function<Map<String, Set<ReferencePath>>, Map<String, VariableFacts>> globalVariables) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Gives the warnings of a stored workflow without an OpenCelium user, so each connector key passes. Only this
	 * package can call it, for the same reason as {@link #examine(WorkflowBody)}.
	 *
	 * @param stored the fields of a workflow that a save has accepted
	 * @return the warnings of the workflow, and always an empty list of errors
	 */
	static CheckResult warningsOf(WorkflowBody stored) {
		return warningsOf(stored, UnaryOperator.identity());
	}

	/**
	 * Gives the warnings of a stored workflow for an OpenCelium user: the warnings of an examination, and 1 more for
	 * each node with a connector that the OpenCelium user cannot use. This is no error here, because the access to a
	 * connector can change after the save. A stored workflow has passed the examination of a save, so this method gives
	 * no errors, and it does not examine the requests and the references: they give no warning, and a small read request
	 * must not cost the time of all references of a large workflow.
	 *
	 * @param stored           the fields of a workflow that a save has accepted
	 * @param usableConnectors gives the keys of a set of connector keys that the OpenCelium user can use; called 1 time
	 *                         or less, and never for a workflow without a connector key
	 * @return the warnings of the workflow, and always an empty list of errors
	 */
	public static CheckResult warningsOf(WorkflowBody stored, UnaryOperator<Set<String>> usableConnectors) {
		Findings findings = new Findings();
		JsonPart draft = JsonPart.of(stored).at(DRAFT);
		DRAFT_FIELDS.examine(draft, findings);
		ConnectorRules.notUsable(draft, usableConnectors)
			.forEach(connector -> findings.addWarning(connector, CheckCode.CONNECTOR_NOT_USABLE));
		return new CheckResult(List.of(), findings.toResult().warnings());
	}

	/**
	 * Gives the warnings of a stored workflow for an OpenCelium user as {@link #warningsOf(WorkflowBody, UnaryOperator)}
	 * does, and also the warnings of each reference to a global variable.
	 *
	 * @param stored           the fields of a workflow that a save has accepted
	 * @param usableConnectors as for {@link #warningsOf(WorkflowBody, UnaryOperator)}
	 * @param globalVariables  as for {@link #examine(WorkflowBody, Map, UnaryOperator, Function)}
	 * @return the warnings of the workflow, and always an empty list of errors
	 */
	public static CheckResult warningsOf(WorkflowBody stored, UnaryOperator<Set<String>> usableConnectors,
			Function<Map<String, Set<ReferencePath>>, Map<String, VariableFacts>> globalVariables) {
		throw new UnsupportedOperationException();
	}

	/** An HTTP client can send the read form of a workflow as the body, so the last 3 fields have no rule. */
	private static FieldTable bodyFields(Map<String, ?> storedNodes, UnaryOperator<Set<String>> usableConnectors) {
		return FieldTable.of(necessary(NAME, WorkflowRules::name), optional(DESCRIPTION, WorkflowRules::description),
				necessary(DRAFT,
						ValueRules.object((draft, errors) -> draft(draft, storedNodes, usableConnectors, errors))),
				optional(KEY, WorkflowRules::ignored), optional("owner", WorkflowRules::ignored),
				optional("warnings", WorkflowRules::ignored));
	}

	/** A text of 1 to {@value #NAME_MAX_LENGTH} characters without a control character. */
	private static void name(JsonPart name, Findings errors) {
		ValueRules.text(name, errors).ifPresent(text -> {
			if (text.isEmpty() || ValueRules.length(text) > NAME_MAX_LENGTH) {
				errors.add(name, CheckCode.OUTSIDE_LIMITS);
			}
			else if (text.codePoints().anyMatch(Character::isISOControl)) {
				errors.add(name, CheckCode.CONTROL_CHARACTER);
			}
		});
	}

	/** A text of {@value #DESCRIPTION_MAX_LENGTH} characters or less. A JSON {@code null} is no description. */
	private static void description(JsonPart description, Findings errors) {
		if (description.value() != null) {
			ValueRules.textOfAtMost(DESCRIPTION_MAX_LENGTH).accept(description, errors);
		}
	}

	/**
	 * The rules of the request come before the rules of the references, which stop when no more error has space. The
	 * connectors come last, because only they can need a query of the database.
	 */
	private static void draft(JsonPart draft, Map<String, ?> storedNodes, UnaryOperator<Set<String>> usableConnectors,
			Findings errors) {
		Optional<JsonPart> tooDeep = DraftLimits.firstPartBelowTheLastLevel(draft);
		if (tooDeep.isPresent()) {
			errors.add(tooDeep.get(), CheckCode.OUTSIDE_LIMITS);
			return;
		}
		DRAFT_FIELDS.examine(draft, errors);
		RequestRules.examine(draft, errors);
		ReferenceRules.examine(draft, errors);
		if (!errors.isFull()) {
			ConnectorRules.notUsable(draft, usableConnectors)
				.forEach(connector -> notUsable(connector, storedNodes, errors));
		}
	}

	/** @param connector the field with the connector key of a node whose connector the OpenCelium user cannot use */
	private static void notUsable(JsonPart connector, Map<String, ?> storedNodes, Findings findings) {
		JsonPart node = connector.parent();
		if (NodeComparison.isUnchanged(node.value(), storedNodes.get(node.step()))) {
			findings.addWarning(connector, CheckCode.CONNECTOR_NOT_USABLE);
		}
		else {
			findings.add(connector, CheckCode.CONNECTOR_NOT_USABLE);
		}
	}

	/** 1 node or more by alias. An incorrect alias does not hide the errors of its node. */
	private static void nodes(JsonPart nodes, Findings errors) {
		if (nodes.children().findAny().isEmpty()) {
			errors.add(nodes, CheckCode.OUTSIDE_LIMITS);
		}
		nodes.children().forEach(node -> {
			if (!Alias.isAlias((String) node.step())) {
				errors.add(node, CheckCode.INVALID_ALIAS);
			}
			NodeRules.examine(node, errors);
		});
	}

	private static void ignored(JsonPart value, Findings errors) {
	}

}
