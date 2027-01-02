package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

import io.opencelium.common.workflow.Alias;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.GlobalVariableReference;
import io.opencelium.core.workflow.OpenPlace;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.StoredDraft;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

public final class WorkflowRules {

	public static final String KEY = "key";

	public static final String NAME = "name";

	public static final String DESCRIPTION = "description";

	public static final String SETTINGS = "settings";

	public static final String DRAFT = "draft";

	public static final String NODES = StoredDraft.NODES;

	public static final String ORDER = StoredDraft.ORDER;

	public static final String LAYOUT = StoredDraft.LAYOUT;

	public static final String CONNECTOR = NodeRules.CONNECTOR;

	public static final String EXPRESSION_KEY = ExpressionRules.EXPRESSION;

	public static final String REFERENCE_START = NodeRules.REFERENCE_START;

	public static final String ESCAPED_REFERENCE_START = NodeRules.ESCAPED_REFERENCE_START;

	public static final int NAME_MAX_LENGTH = 100;

	public static final int NODE_NAME_MAX_LENGTH = NodeRules.NAME_MAX_LENGTH;

	public static final int ORDER_MAX_LEVELS = OrderRules.MAX_LEVELS;

	public static final int CODE_MAX_CHARACTERS = ScriptCodeRules.MAX_CHARACTERS;

	public static final String SCRIPT_INPUTS = ScriptRules.INPUTS;

	public static final int SCRIPT_MAX_INPUTS = ScriptRules.MAX_INPUTS;

	private static final int NAME_MIN_LENGTH = 1;

	private static final int DESCRIPTION_MAX_LENGTH = 1_000;

	private static final Set<CheckCode> NOT_USABLE = Set.of(CheckCode.CONNECTOR_NOT_USABLE,
			CheckCode.GLOBAL_VARIABLE_NOT_USABLE);

	private static final AdminSettings LARGEST_LIMITS = new AdminSettings(null, Integer.MAX_VALUE, Integer.MAX_VALUE);

	static final Optional<ScriptEngine> EACH_CODE_CORRECT = Optional
		.of((_, _, _) -> new ScriptCheck.Correct());

	private static final FieldTable DRAFT_FIELDS = FieldTable.of(
			necessary(NODES, ValueRules.object(WorkflowRules::nodes)),
			necessary(ORDER, ValueRules.list(OrderRules::examine)),
			optional(LAYOUT, ValueRules.object(DraftLimits::examine)));

	private WorkflowRules() {
	}

	/**
	 * This method and its variants without {@code public} skip a part of the examination, so no endpoint may call them.
	 */
	static CheckResult examine(WorkflowBody body) {
		return examine(body, UnaryOperator.identity());
	}

	static CheckResult examine(WorkflowBody body, UnaryOperator<Set<String>> usableConnectors) {
		return examine(body, Map.of(), usableConnectors);
	}

	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes,
			UnaryOperator<Set<String>> usableConnectors) {
		return examine(body, storedNodes, usableConnectors, GlobalVariableRules::eachUsable);
	}

	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes, Optional<ScriptEngine> scriptEngine) {
		return examine(body, WorkflowSettings.NO_CHOICE, storedNodes, List.of(), true, LARGEST_LIMITS,
				UnaryOperator.identity(), UnaryOperator.identity(), GlobalVariableRules::eachUsable, scriptEngine);
	}

	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes,
			UnaryOperator<Set<String>> usableConnectors,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, storedNodes, List.of(), true, usableConnectors, globalVariables);
	}

	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes, List<?> storedOrder,
			boolean sentByTheOwner, UnaryOperator<Set<String>> usableConnectors,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, storedNodes, storedOrder, sentByTheOwner, usableConnectors, UnaryOperator.identity(),
				globalVariables);
	}

	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes, List<?> storedOrder,
			boolean sentByTheOwner, UnaryOperator<Set<String>> usableConnectors,
			UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, WorkflowSettings.NO_CHOICE, storedNodes, storedOrder, sentByTheOwner, LARGEST_LIMITS,
				usableConnectors, publicItems, globalVariables);
	}

	static CheckResult examine(WorkflowBody body, WorkflowSettings storedSettings, Map<String, ?> storedNodes,
			List<?> storedOrder, boolean sentByTheOwner, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, storedSettings, storedNodes, storedOrder, sentByTheOwner, adminSettings, usableConnectors,
				publicItems, globalVariables, EACH_CODE_CORRECT);
	}

	static CheckResult examineNew(WorkflowBody body, UnaryOperator<Set<String>> usableConnectors,
			UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examineNew(body, LARGEST_LIMITS, usableConnectors, publicItems, globalVariables, EACH_CODE_CORRECT);
	}

	public static CheckResult examineNew(WorkflowBody body, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables,
			Optional<ScriptEngine> scriptEngine) {
		return examine(body, WorkflowSettings.NO_CHOICE, Map.of(), List.of(), true, adminSettings, usableConnectors,
				publicItems, globalVariables, scriptEngine);
	}

	public static CheckResult examine(WorkflowBody body, WorkflowSettings storedSettings, Map<String, ?> storedNodes,
			List<?> storedOrder, boolean sentByTheOwner, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables,
			Optional<ScriptEngine> scriptEngine) {
		JsonPart workflow = JsonPart.of(body);
		// A run uses the access levels of the owner. By a change of the nodes or of their order, another OpenCelium
		// user could send the data of a connector of the owner to an address of their own. So this sender needs the
		// access for each node.
		boolean needsEachNode = !sentByTheOwner
				&& !NodeComparison.hasOnlyUnchangedNodesInTheSameOrder(workflow.at(DRAFT), storedNodes, storedOrder);
		Findings findings = new Findings(node -> NodeComparison.isUnchanged(node, storedNodes),
				needsEachNode ? NOT_USABLE : Set.of());
		List<String> names = new ArrayList<>();
		bodyFields(storedSettings, adminSettings, usableConnectors, publicItems, (pathsByName, addresses) -> {
			names.addAll(pathsByName.keySet());
			return globalVariables.apply(pathsByName, addresses);
		}, scriptEngine).examine(workflow, findings);
		return findings.toResult(names.stream().sorted().toList());
	}

	static CheckResult warningsOf(WorkflowBody stored) {
		return warningsOf(stored, UnaryOperator.identity(), GlobalVariableRules::eachUsable);
	}

	static CheckResult warningsOf(WorkflowBody stored, UnaryOperator<Set<String>> usableConnectors,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return warningsOf(stored, usableConnectors, UnaryOperator.identity(), globalVariables);
	}

	static CheckResult warningsOf(WorkflowBody stored, UnaryOperator<Set<String>> usableConnectors,
			UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return warningsOf(stored, LARGEST_LIMITS, usableConnectors, publicItems, globalVariables);
	}

	/**
	 * Leaves out {@link RequestRules} and {@link ReferenceRules#examine}, which give only errors: a small read request
	 * must not cost the time of all references of a large workflow.
	 */
	public static CheckResult warningsOf(WorkflowBody stored, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		Findings findings = Findings.ofAStoredWorkflow();
		JsonPart workflow = JsonPart.of(stored);
		JsonPart settings = workflow.at(SETTINGS);
		if (settings.value() instanceof Map<?, ?> choices) {
			// Each choice is the stored one, so each finding is a warning.
			AdminLimitRules.examine(settings, WorkflowSettings.of(choices), adminSettings, findings);
		}
		JsonPart draft = workflow.at(DRAFT);
		DRAFT_FIELDS.examine(draft, findings);
		DraftScripts scripts = DraftScripts.of(draft);
		CorrectExpressions expressions = ExpressionRules.examine(draft, scripts, findings);
		connectors(draft, usableConnectors, findings);
		GlobalVariableRules.examine(ReferenceRules.globalVariableTexts(draft, scripts, expressions), globalVariables,
				findings);
		OpenPlaceRules.examine(scripts, findings);
		PlaceholderRules.examine(expressions, publicItems, findings);
		ScriptRules.referencesInCode(scripts, findings);
		ContentTypeRules.examine(draft, findings);
		RetryRules.notSafe(draft, findings);
		ScriptRules.placeholdersInInputs(scripts, findings);
		ExpressionRules.quotedReferences(expressions, findings);
		OrderRules.emptyBlocks(draft.at(ORDER), findings);
		return findings.toResult(List.of());
	}

	/**
	 * This method and {@link #globalVariableReferencesOf} examine no access: the caller must do it for the owner of the
	 * workflow, whose access levels a run uses.
	 */
	public static List<ConnectorUse> connectorUsesOf(Map<String, ?> storedNodes) {
		return ConnectorRules.usesOf(draftWith(storedNodes));
	}

	public static List<GlobalVariableReference> globalVariableReferencesOf(Map<String, ?> storedNodes) {
		JsonPart draft = draftWith(storedNodes);
		DraftScripts scripts = DraftScripts.of(draft);
		CorrectExpressions expressions = ExpressionRules.examine(draft, scripts, Findings.ofAStoredWorkflow());
		return GlobalVariableRules.referencesOf(ReferenceRules.globalVariableTexts(draft, scripts, expressions));
	}

	public static List<OpenPlace> openPlacesOf(Map<String, ?> storedNodes) {
		return OpenPlaceRules.openPlacesOf(DraftScripts.of(draftWith(storedNodes)));
	}

	private static JsonPart draftWith(Map<String, ?> storedNodes) {
		return JsonPart.of(new WorkflowBody(Map.of(DRAFT, Map.of(NODES, storedNodes)))).at(DRAFT);
	}

	public static List<OrderEntry> orderOf(Map<String, ?> storedNodes, List<?> storedOrder) {
		JsonPart draft = JsonPart
			.of(new WorkflowBody(Map.of(DRAFT, Map.of(NODES, storedNodes, ORDER, storedOrder))))
			.at(DRAFT);
		return OrderRules.completeEntries(draft.at(ORDER), draft.at(NODES))
			.orElseThrow(() -> new IllegalStateException("The stored order of the workflow does not name each node exactly 1"
					+ " time, or a stored node has an unknown node type."));
	}

	/**
	 * The settings come before the draft, so that many findings of the nodes do not hide theirs. An HTTP client can
	 * send the read form back as the body, so the last 5 fields are permitted.
	 */
	private static FieldTable bodyFields(WorkflowSettings storedSettings, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables,
			Optional<ScriptEngine> scriptEngine) {
		return FieldTable.of(necessary(NAME, WorkflowRules::name), optional(DESCRIPTION, WorkflowRules::description),
				optional(SETTINGS, ValueRules.object((settings, errors) -> {
					SettingsRules.examine(settings, errors);
					AdminLimitRules.examine(settings, storedSettings, adminSettings, errors);
				})),
				necessary(DRAFT, ValueRules.object((draft, errors) -> draft(draft, usableConnectors, publicItems,
						globalVariables, scriptEngine, errors))),
				optional(KEY, WorkflowRules::ignored), optional("owner", WorkflowRules::ignored),
				optional("access", WorkflowRules::ignored), optional("appliedSettings", WorkflowRules::ignored),
				optional("warnings", WorkflowRules::ignored));
	}

	static void name(JsonPart name, Findings errors) {
		ValueRules.nameWithin(NAME_MIN_LENGTH, NAME_MAX_LENGTH).accept(name, errors);
	}

	static void description(JsonPart description, Findings errors) {
		if (description.value() != null) {
			ValueRules.textOfAtMost(DESCRIPTION_MAX_LENGTH).accept(description, errors);
		}
	}

	/**
	 * The order matters: a result that is full before the connectors needs no query. The rules from the open places on
	 * can give many warnings, which must not hide one of a connector or a global variable. The check of the codes needs
	 * the most time, so it is the last one.
	 */
	static void draft(JsonPart draft, UnaryOperator<Set<String>> usableConnectors,
			UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables,
			Optional<ScriptEngine> scriptEngine, Findings errors) {
		Optional<JsonPart> tooDeep = DraftLimits.firstPartBelowTheLastLevel(draft);
		if (tooDeep.isPresent()) {
			errors.add(tooDeep.get(), CheckCode.OUTSIDE_LIMITS);
			return;
		}
		DRAFT_FIELDS.examine(draft, errors);
		DraftScripts scripts = DraftScripts.of(draft);
		ScriptRules.examine(scripts, errors);
		CorrectExpressions expressions = ExpressionRules.examine(draft, scripts, errors);
		RequestRules.examine(draft, expressions, errors);
		SplitRules.examineLists(draft, errors);
		List<GlobalVariableText> globalVariableTexts = ReferenceRules.examine(draft, scripts, expressions, errors);
		if (!errors.isFull()) {
			connectors(draft, usableConnectors, errors);
		}
		if (!errors.isFull()) {
			GlobalVariableRules.examine(globalVariableTexts, globalVariables, errors);
		}
		OpenPlaceRules.examine(scripts, errors);
		if (!errors.isFull()) {
			PlaceholderRules.examine(expressions, publicItems, errors);
		}
		ScriptRules.referencesInCode(scripts, errors);
		ContentTypeRules.examine(draft, errors);
		RetryRules.notSafe(draft, errors);
		ScriptRules.placeholdersInInputs(scripts, errors);
		ExpressionRules.quotedReferences(expressions, errors);
		OrderRules.emptyBlocks(draft.at(ORDER), errors);
		if (!errors.isFull()) {
			ScriptCodeRules.examine(draft, scripts, scriptEngine, errors);
		}
	}

	private static void connectors(JsonPart draft, UnaryOperator<Set<String>> usableConnectors, Findings findings) {
		ConnectorRules.notUsable(draft, usableConnectors)
			.forEach(connector -> findings.addByChange(connector, CheckCode.CONNECTOR_NOT_USABLE));
	}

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

	static void ignored(JsonPart value, Findings errors) {
	}

}
