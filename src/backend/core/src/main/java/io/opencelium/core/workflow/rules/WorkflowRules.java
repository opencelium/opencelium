package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.workflow.Alias;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

/**
 * The rules of a workflow: the fields of its body, the fields of each node by the type of the node, the order of the
 * nodes, the references of the nodes, and the limits of its draft. The examination names each error of the body, so
 * that 1 response gives all of them: an incorrect part hides no error of another part. The 1 exception is a draft with
 * too many levels, which has only that error, because the other rules go through the levels with recursion.
 */
public final class WorkflowRules {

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

	private static final int NAME_MAX_LENGTH = 100;

	private static final int DESCRIPTION_MAX_LENGTH = 1_000;

	private static final FieldTable DRAFT_FIELDS = FieldTable.of(
			necessary(NODES, ValueRules.object(WorkflowRules::nodes)),
			necessary(ORDER, ValueRules.list(OrderRules::examine)),
			optional(LAYOUT, ValueRules.object(DraftLimits::examine)));

	/** An HTTP client can send the read form of a workflow as the body, so the last 3 fields have no rule. */
	private static final FieldTable BODY_FIELDS = FieldTable.of(necessary(NAME, WorkflowRules::name),
			optional(DESCRIPTION, WorkflowRules::description),
			necessary(DRAFT, ValueRules.object(WorkflowRules::draft)),
			optional("key", WorkflowRules::ignored), optional("owner", WorkflowRules::ignored),
			optional("warnings", WorkflowRules::ignored));

	private WorkflowRules() {
	}

	/**
	 * @param body the body of a workflow, which can break each rule
	 * @return the errors and the warnings of the workflow; no error when the workflow keeps the rules
	 */
	public static CheckResult examine(WorkflowBody body) {
		Findings findings = new Findings();
		BODY_FIELDS.examine(JsonPart.of(body), findings);
		return findings.toResult();
	}

	/**
	 * Gives the warnings of a stored workflow, the same as {@link #examine}. A stored workflow has passed the
	 * examination of a save, so this method gives no errors, and it does not examine the references: they give no
	 * warning, and a small read request must not cost the time of all references of a large workflow.
	 *
	 * @param stored the fields of a workflow that a save has accepted
	 * @return the warnings of the workflow, and always an empty list of errors
	 */
	public static CheckResult warningsOf(WorkflowBody stored) {
		Findings findings = new Findings();
		DRAFT_FIELDS.examine(JsonPart.of(stored).at(DRAFT), findings);
		return new CheckResult(List.of(), findings.toResult().warnings());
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

	private static void draft(JsonPart draft, Findings errors) {
		Optional<JsonPart> tooDeep = DraftLimits.firstPartBelowTheLastLevel(draft);
		if (tooDeep.isPresent()) {
			errors.add(tooDeep.get(), CheckCode.OUTSIDE_LIMITS);
			return;
		}
		DRAFT_FIELDS.examine(draft, errors);
		ReferenceRules.examine(draft, errors);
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
