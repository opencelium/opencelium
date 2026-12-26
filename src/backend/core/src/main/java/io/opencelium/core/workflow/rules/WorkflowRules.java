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
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

/**
 * The rules of a workflow: the fields of its body, its settings, the fields of each node by the type of the node, the
 * order of the nodes, the request, the scripts, the expressions, the references, the connector and the global variables of
 * the nodes, and the limits of its draft. The examination names each error of the body, so that 1 response gives all of
 * them: an incorrect part hides no error of another part. The 1 exception is a draft with too many levels, which has only
 * that error, because the other rules go through the levels with recursion.
 * <p>
 * The rules read no data of another feature. The caller gives the connectors that the OpenCelium user can use, the public
 * items of these connectors and the facts of the global variables as 3 functions. Their results take part in the same
 * examination, so the limits of the result apply to all errors and warnings together. The caller also gives the admin
 * limits of the settings. For a change, it also gives the settings, the nodes and the order of the stored workflow and
 * tells if the sender is its owner. The rules of the connector, of the placeholders in the expressions and of the global
 * variables are stricter for a new or changed node than for a node without a change, and the rules of the admin limits
 * are stricter for a new or changed choice. The rules of the connector and of the global variables are also stricter for
 * another sender than for the owner.
 * <p>
 * The caller also gives the script engine of the installation, which examines the code of each script in a new or changed
 * node. This needs far more time than the other rules, so it comes after all of them. The examination of an installation
 * without a script engine refuses each new or changed script. The warnings of a stored workflow examine no code.
 */
public final class WorkflowRules {

	/**
	 * The field of the body with the workflow key. It has no rule, because a read form has it too: only the check of a
	 * workflow uses it, for the stored workflow that it compares the settings and the nodes with.
	 */
	public static final String KEY = "key";

	/** The field of the body with the workflow name. */
	public static final String NAME = "name";

	/** The field of the body with the description. */
	public static final String DESCRIPTION = "description";

	/** The field of the body with the settings of the workflow. */
	public static final String SETTINGS = "settings";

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

	/** The codes of a node whose connector or global variable the OpenCelium user cannot use. */
	private static final Set<CheckCode> NOT_USABLE = Set.of(CheckCode.CONNECTOR_NOT_USABLE,
			CheckCode.GLOBAL_VARIABLE_NOT_USABLE);

	/** The largest limits that an installation admin can set, for an examination without admin settings. */
	private static final AdminSettings LARGEST_LIMITS = new AdminSettings(null, Integer.MAX_VALUE, true,
			Integer.MAX_VALUE);

	/** Accepts the code of each script, for an examination without the script engine of the installation. */
	private static final Optional<ScriptEngine> EACH_CODE_CORRECT = Optional
		.of((_, _, _) -> new ScriptCheck.Correct());

	private static final FieldTable DRAFT_FIELDS = FieldTable.of(
			necessary(NODES, ValueRules.object(WorkflowRules::nodes)),
			necessary(ORDER, ValueRules.list(OrderRules::examine)),
			optional(LAYOUT, ValueRules.object(DraftLimits::examine)));

	private WorkflowRules() {
	}

	/**
	 * Examines a new workflow without an OpenCelium user, so each connector key, each global variable and each placeholder
	 * of a node with a connector passes. Only this package can call this method and the 8 next ones, so that no endpoint
	 * skips a part of the examination by mistake. Without other arguments, they examine the settings with the largest admin
	 * limits and without a stored choice, and they accept the code of each script.
	 *
	 * @param body the body of a workflow, which can break each rule
	 * @return the errors and the warnings of the workflow; no error when the workflow keeps the rules
	 */
	static CheckResult examine(WorkflowBody body) {
		return examine(body, UnaryOperator.identity());
	}

	/** Examines a new workflow with the connectors of an OpenCelium user, and each global variable passes. */
	static CheckResult examine(WorkflowBody body, UnaryOperator<Set<String>> usableConnectors) {
		return examine(body, Map.of(), usableConnectors);
	}

	/** Examines a workflow with stored nodes and the connectors of an OpenCelium user, and each global variable passes. */
	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes,
			UnaryOperator<Set<String>> usableConnectors) {
		return examine(body, storedNodes, usableConnectors, GlobalVariableRules::eachUsable);
	}

	/**
	 * Examines a workflow with stored nodes and with the script engine of the installation. Each connector, each global
	 * variable and each placeholder of a node with a connector passes.
	 *
	 * @param scriptEngine the script engine that examines the code of each script in a new or changed node; empty for an
	 *                     installation without one, which refuses such a script
	 */
	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes, Optional<ScriptEngine> scriptEngine) {
		return examine(body, WorkflowSettings.NO_CHOICE, storedNodes, List.of(), true, LARGEST_LIMITS,
				UnaryOperator.identity(), UnaryOperator.identity(), GlobalVariableRules::eachUsable, scriptEngine);
	}

	/** Examines a workflow with stored nodes for its owner, for whom a change of the order has no effect on the rules. */
	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes,
			UnaryOperator<Set<String>> usableConnectors,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, storedNodes, List.of(), true, usableConnectors, globalVariables);
	}

	/** Examines a change of a stored workflow, and each placeholder in an expression of a node with a connector passes. */
	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes, List<?> storedOrder,
			boolean sentByTheOwner, UnaryOperator<Set<String>> usableConnectors,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, storedNodes, storedOrder, sentByTheOwner, usableConnectors, UnaryOperator.identity(),
				globalVariables);
	}

	/** Examines a change of a stored workflow with the public items of the connectors for an OpenCelium user. */
	static CheckResult examine(WorkflowBody body, Map<String, ?> storedNodes, List<?> storedOrder,
			boolean sentByTheOwner, UnaryOperator<Set<String>> usableConnectors,
			UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, WorkflowSettings.NO_CHOICE, storedNodes, storedOrder, sentByTheOwner, LARGEST_LIMITS,
				usableConnectors, publicItems, globalVariables);
	}

	/** Examines a change of a stored workflow with its settings and with the admin limits. */
	static CheckResult examine(WorkflowBody body, WorkflowSettings storedSettings, Map<String, ?> storedNodes,
			List<?> storedOrder, boolean sentByTheOwner, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examine(body, storedSettings, storedNodes, storedOrder, sentByTheOwner, adminSettings, usableConnectors,
				publicItems, globalVariables, EACH_CODE_CORRECT);
	}

	/** Examines a new workflow with the public items of the connectors for an OpenCelium user. */
	static CheckResult examineNew(WorkflowBody body, UnaryOperator<Set<String>> usableConnectors,
			UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return examineNew(body, LARGEST_LIMITS, usableConnectors, publicItems, globalVariables, EACH_CODE_CORRECT);
	}

	/**
	 * Examines a new workflow for the OpenCelium user who sends it and who becomes its owner. The rules are those of
	 * {@link #examine(WorkflowBody, WorkflowSettings, Map, List, boolean, AdminSettings, UnaryOperator, UnaryOperator,
	 * BiFunction, Optional)}. Each node is a new node, and each choice of the settings is a new choice.
	 *
	 * @param body             the body of a workflow, which can break each rule
	 * @param adminSettings    the admin limits, which no choice can exceed
	 * @param usableConnectors gives the keys of a set of connector keys that the sender can use, called as for a change
	 * @param publicItems      gives the public items of the connectors of the nodes for the sender, called as for a change
	 * @param globalVariables  gives the facts of each name of a global variable for the sender, called as for a change
	 * @param scriptEngine     the script engine of the installation, called as for a change; empty when it has none
	 * @return the errors and the warnings of the workflow, and the names of its global variables; no error when the
	 *         workflow keeps the rules
	 * @throws ScriptsBusyException when no thread of the script engine was free in time
	 */
	public static CheckResult examineNew(WorkflowBody body, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables,
			Optional<ScriptEngine> scriptEngine) {
		return examine(body, WorkflowSettings.NO_CHOICE, Map.of(), List.of(), true, adminSettings, usableConnectors,
				publicItems, globalVariables, scriptEngine);
	}

	/**
	 * Examines a change of a stored workflow for the OpenCelium user who sends it, and compares its settings and its nodes
	 * with the stored ones. A new or changed choice of the settings above an admin limit is an error. The same choice
	 * without a change is a warning, because an installation admin can lower a limit after the save. The examination
	 * compares each choice alone, also in the object of the full log.
	 * <p>
	 * A new or changed node with a connector or a global variable that the sender cannot use is an error, and also one
	 * with a global variable whose workflow limit does not have the workflow, and one with a secret global variable at a
	 * place or for an address that is not permitted. The same node without a change is a warning, because the access and
	 * the global variable can change after the save, and that must not stop each later save of the workflow. A node has a
	 * change when a field other than {@code name} differs from the stored node with the same alias. 2 numbers with the
	 * same value are equal, also with different digits.
	 * <p>
	 * The first placeholder of an expression that names no public item of the connector of its node is an error at a new
	 * and at a changed node, and a warning at a node without a change, for each sender. Each placeholder in an expression
	 * of a node without a connector is such a placeholder. A node whose connector the sender cannot use gets only the
	 * finding of the connector.
	 * <p>
	 * A run uses the access levels of the owner, so a new node of another OpenCelium user could send the data of a connector
	 * of the owner to an address of that OpenCelium user. Thus, when the sender is not the owner and the change is more than
	 * a new name, description, setting, layout or name of a node, a connector and a global variable that the sender cannot
	 * use are an error at each node, also at a node without a change. A change of the order, a new node, a changed node and
	 * a removed node are such a change. Each other finding at a node without a change stays as for the owner.
	 * <p>
	 * A reference that reads the headers of a node with a secret global variable is an error at each node, because it would
	 * copy the secret. A reference in a quoted text of an expression, a path that finds nothing in the value of a global
	 * variable, and a credential header with a global variable that is not secret, are a warning at each node. The same
	 * applies to the start of a reference in the code of a script, and to a placeholder outside an expression in an input of
	 * a script of a connector operation.
	 * <p>
	 * The script engine examines the code of each script in a new or changed node, after all other rules. A node without a
	 * change gets no check of its code, so a new script engine does not stop each later save of the workflow. An
	 * installation without a script engine refuses a script in a new or changed node.
	 *
	 * @param body             the body of a workflow, which can break each rule
	 * @param storedSettings   the choices of the stored workflow
	 * @param storedNodes      the nodes of the stored workflow by alias, each as a JSON value
	 * @param storedOrder      the entries of the order of the stored workflow, each as a JSON value
	 * @param sentByTheOwner   {@code true} when the sender is the owner of the stored workflow
	 * @param adminSettings    the admin limits, which can be lower than at the last save
	 * @param usableConnectors gives the keys of a set of connector keys that the sender can use. The examination calls it 1
	 *                         time or less: never for a workflow without a readable connector key, and never when the
	 *                         result has no space for 1 more error.
	 * @param publicItems      gives the names of the public items among the item names in the expressions of the nodes of
	 *                         each connector, both by connector key. A connector that the sender cannot use is not in the
	 *                         answer. The examination calls it 1 time or less: never for a workflow without a placeholder
	 *                         in an expression of a node with a connector, and never when the result has no space for 1
	 *                         more error.
	 * @param globalVariables  gives the facts of each name of a global variable for the sender, from the names with the
	 *                         paths of their references and from the address of each raw request with a global variable in
	 *                         a header, as {@code scheme://host:port}. The examination calls it 1 time or less: never for
	 *                         a workflow without a reference to a global variable, and never when the result has no space
	 *                         for 1 more error.
	 * @param scriptEngine     the script engine of the installation, called 1 time or less for each script and never when the
	 *                         result has no space for 1 more error; empty when the installation has none
	 * @return the errors and the warnings of the workflow, and the names of its global variables; no error when the
	 *         workflow keeps the rules
	 * @throws ScriptsBusyException when no thread of the script engine was free in time
	 */
	public static CheckResult examine(WorkflowBody body, WorkflowSettings storedSettings, Map<String, ?> storedNodes,
			List<?> storedOrder, boolean sentByTheOwner, AdminSettings adminSettings,
			UnaryOperator<Set<String>> usableConnectors, UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables,
			Optional<ScriptEngine> scriptEngine) {
		JsonPart workflow = JsonPart.of(body);
		boolean needsEachNode = !sentByTheOwner
				&& !NodeComparison.hasOnlyUnchangedNodesInTheSameOrder(workflow.at(DRAFT), storedNodes, storedOrder);
		Findings findings = new Findings(node -> NodeComparison.isUnchanged(node, storedNodes),
				needsEachNode ? NOT_USABLE : Set.of());
		List<String> names = new ArrayList<>();
		bodyFields(storedSettings, adminSettings, usableConnectors, publicItems, (pathsByName, addresses) -> {
			// The rules ask 1 time for the facts of all names in the nodes, so the question gives the names of the workflow.
			names.addAll(pathsByName.keySet());
			return globalVariables.apply(pathsByName, addresses);
		}, scriptEngine).examine(workflow, findings);
		return findings.toResult(names.stream().sorted().toList());
	}

	/**
	 * Gives the warnings of a stored workflow without an OpenCelium user, so each connector key, each global variable and
	 * each placeholder of a node with a connector passes. Only this package can call this method and the 2 next ones, for
	 * the same reason and with the same admin limits as {@link #examine(WorkflowBody)}.
	 *
	 * @param stored the fields of a workflow that a save has accepted
	 * @return the warnings of the workflow, and always an empty list of errors
	 */
	static CheckResult warningsOf(WorkflowBody stored) {
		return warningsOf(stored, UnaryOperator.identity(), GlobalVariableRules::eachUsable);
	}

	/** Gives the warnings of a stored workflow, and each placeholder in an expression of a node with a connector passes. */
	static CheckResult warningsOf(WorkflowBody stored, UnaryOperator<Set<String>> usableConnectors,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return warningsOf(stored, usableConnectors, UnaryOperator.identity(), globalVariables);
	}

	/** Gives the warnings of a stored workflow with the public items of the connectors for an OpenCelium user. */
	static CheckResult warningsOf(WorkflowBody stored, UnaryOperator<Set<String>> usableConnectors,
			UnaryOperator<Map<String, Set<String>>> publicItems,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		return warningsOf(stored, LARGEST_LIMITS, usableConnectors, publicItems, globalVariables);
	}

	/**
	 * Gives the warnings of a stored workflow for an OpenCelium user: the warnings of an examination, and 1 more for each
	 * node with a connector that the OpenCelium user cannot use, for each expression with a placeholder that names no
	 * public item of the connector of its node, for each text with a reference to a global variable that breaks a rule, and
	 * for each choice of the settings above an admin limit. These are no errors here, because the access, the invoker, the
	 * global variable and the admin limit can change after the save. A stored workflow has passed the examination of a
	 * save, so this method gives no errors. Of the settings, it examines only the admin limits, so a stored zone name that
	 * is unknown now gives nothing. Of the requests, it examines only the media types. The other rules of a request and the
	 * other references give no warning, and a small read request must not cost the time of all references of a large
	 * workflow. It reads the expressions, which can have a warning, up to the limits of all patterns together. When that
	 * save accepted a zone name or an expression that is incorrect now, the next save gives the error.
	 *
	 * @param stored           the fields of a workflow that a save has accepted, with its settings
	 * @param adminSettings    the admin limits, which can be lower than at the save
	 * @param usableConnectors gives the keys of a set of connector keys that the OpenCelium user can use; called 1 time
	 *                         or less, and never for a workflow without a connector key
	 * @param publicItems      gives the public items of the connectors of the nodes for the OpenCelium user, as for a
	 *                         change; called 1 time or less, and never for a workflow without a placeholder in an
	 *                         expression of a node with a connector
	 * @param globalVariables  gives the facts of each name of a global variable for the OpenCelium user, from the names
	 *                         with the paths of their references and from the addresses of the raw requests, as for a
	 *                         change; called 1 time or less, and never for a workflow without a reference to a global
	 *                         variable
	 * @return the warnings of the workflow, and always an empty list of errors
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
		PlaceholderRules.examine(expressions, publicItems, findings);
		ScriptRules.referencesInCode(scripts, findings);
		ContentTypeRules.examine(draft, findings);
		ScriptRules.placeholdersInInputs(scripts, findings);
		ExpressionRules.quotedReferences(expressions, findings);
		return findings.toResult(List.of());
	}

	/**
	 * Finds the connector of each connector operation of a stored workflow for the start of a run. This method examines no
	 * rule: the caller examines the connectors for the owner of the workflow. The nodes hold also those in a block of an
	 * IF, a LOOP or a Parallel, so the result has these too.
	 *
	 * @param storedNodes the nodes of the stored workflow by alias, each as a JSON value
	 * @return the connector key of each connector operation with the alias of the node and the JSON Pointer of the key, in
	 *         the order of the nodes; a node of each other type gives nothing
	 */
	public static List<ConnectorUse> connectorUsesOf(Map<String, ?> storedNodes) {
		return ConnectorRules.usesOf(draftWith(storedNodes));
	}

	/**
	 * Finds the references to global variables in a stored workflow for the start of a run, with the same readers as the
	 * examination of a save. This method examines no rule: the caller examines the global variables for the owner of the
	 * workflow. The nodes hold also those in a block of an IF, a LOOP or a Parallel, so the result has these too.
	 *
	 * @param storedNodes the nodes of the stored workflow by alias, each as a JSON value
	 * @return each name of a global variable in each text of a node, 1 time for each text: first the texts outside the
	 *         scripts in the order of the nodes, then the inputs of the script nodes, and then those of the scripts in the
	 *         fields. A reference in a quoted text of an expression is only a text, so it is not in the result.
	 */
	public static List<GlobalVariableReference> globalVariableReferencesOf(Map<String, ?> storedNodes) {
		JsonPart draft = draftWith(storedNodes);
		DraftScripts scripts = DraftScripts.of(draft);
		CorrectExpressions expressions = ExpressionRules.examine(draft, scripts, Findings.ofAStoredWorkflow());
		return GlobalVariableRules.referencesOf(ReferenceRules.globalVariableTexts(draft, scripts, expressions));
	}

	/** The draft of a stored workflow with only its nodes. */
	private static JsonPart draftWith(Map<String, ?> storedNodes) {
		return JsonPart.of(new WorkflowBody(Map.of(DRAFT, Map.of(NODES, storedNodes)))).at(DRAFT);
	}

	/**
	 * Gives the order of a stored workflow for the start of a run. A save accepted the order, so it names each node 1 time.
	 * But another version of core can have saved it, with a node type that this version does not know. A run must not leave
	 * out a node or an entry without a message, so such an order gives an exception.
	 *
	 * @param storedNodes the nodes of the stored workflow by alias, each as a JSON value
	 * @param storedOrder the entries of the order of the same workflow, each as a JSON value
	 * @return the entries of the order, which name each node exactly 1 time
	 * @throws IllegalStateException when a node has an unknown node type, when the order does not name each node exactly 1
	 *                               time, and when an entry names an unknown node; the text names no stored value
	 */
	public static List<OrderEntry> orderOf(Map<String, ?> storedNodes, List<?> storedOrder) {
		JsonPart draft = JsonPart
			.of(new WorkflowBody(Map.of(DRAFT, Map.of(NODES, storedNodes, ORDER, storedOrder))))
			.at(DRAFT);
		return OrderRules.completeEntries(draft.at(ORDER), draft.at(NODES))
			.orElseThrow(() -> new IllegalStateException("The stored order of the workflow does not name each node exactly 1"
					+ " time, or a stored node has an unknown node type."));
	}

	/**
	 * An HTTP client can send the read form of a workflow as the body, so the last 5 fields have no rule. The settings come
	 * before the draft: the nodes can have more errors and warnings than the result has space for, and they must not hide
	 * the finding of a setting.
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
	 * The rules of the expressions come first, because the rules of the request, of the references and of the placeholders
	 * use the places that they find. The rules of the references come after those of the request, and they stop when no more
	 * error has space. The connectors, the global variables and the placeholders come after them, because only they can need
	 * a query of the database. The warnings of the placeholders, then of the codes of the scripts, of the media types, of
	 * the placeholders in the inputs of the scripts and of the quoted texts, come last: a workflow can have more of them
	 * than the result has space for, and they must not hide a warning of a connector or of a global variable. A script has
	 * 1 warning for its code, so it comes before the others, of which 1 script or 1 request can have many. The check of the
	 * code of the scripts comes after all of them, because it needs the most time.
	 */
	private static void draft(JsonPart draft, UnaryOperator<Set<String>> usableConnectors,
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
		List<GlobalVariableText> globalVariableTexts = ReferenceRules.examine(draft, scripts, expressions, errors);
		if (!errors.isFull()) {
			connectors(draft, usableConnectors, errors);
		}
		if (!errors.isFull()) {
			GlobalVariableRules.examine(globalVariableTexts, globalVariables, errors);
		}
		if (!errors.isFull()) {
			PlaceholderRules.examine(expressions, publicItems, errors);
		}
		ScriptRules.referencesInCode(scripts, errors);
		ContentTypeRules.examine(draft, errors);
		ScriptRules.placeholdersInInputs(scripts, errors);
		ExpressionRules.quotedReferences(expressions, errors);
		if (!errors.isFull()) {
			ScriptCodeRules.examine(draft, scripts, scriptEngine, errors);
		}
	}

	private static void connectors(JsonPart draft, UnaryOperator<Set<String>> usableConnectors, Findings findings) {
		ConnectorRules.notUsable(draft, usableConnectors)
			.forEach(connector -> findings.addByChange(connector, CheckCode.CONNECTOR_NOT_USABLE));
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
