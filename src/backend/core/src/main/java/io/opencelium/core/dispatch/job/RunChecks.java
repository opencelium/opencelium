package io.opencelium.core.dispatch.job;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.connector.runs.RunConnectors;
import io.opencelium.core.connector.runs.RunGathering;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.core.secrets.run.JobMessageSeal;
import io.opencelium.core.variables.runs.RunGlobalVariable;
import io.opencelium.core.variables.runs.RunGlobalVariables;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.GlobalVariableReference;
import io.opencelium.core.workflow.WorkflowForStart;

/**
 * The checks of a workflow at the turn of a run. A run uses the access levels of the owner of the workflow, whoever starts
 * it. An access level, the owner, a connector and a global variable can change after the save of the workflow, and also
 * while the run waits. So the checks read the owner, each connector and each global variable of the nodes at each turn.
 * <p>
 * The checks look for all errors, also for the connectors of a locked owner and for a node that the run possibly does
 * not reach, so that 1 run shows as much as possible of what a person must repair. An error names a node, a place, the
 * names of items and the name of a global variable, which the text of the node shows too. It holds no value of a node, of
 * a connector or of a global variable and no name of a connector, because each OpenCelium user who can read the run
 * record sees it.
 * <p>
 * The checks also give the data of each connector and of each global variable for the job message, because the check and
 * the data must come from the same read. A workflow can have thousands of nodes, and the values of a connector or of a
 * global variable can have some megabytes. So the checks keep the data only up to 1 limit for both, ask for a limited
 * number of connectors at a time and end at the last permitted error. The connectors count first. After the limit of the
 * data, the checks go on without data, and a run without another error then fails because of the limit. The item names of
 * all errors together have a limit, so a run record always has space in a document of the database.
 */
@Service
class RunChecks {

	/** The most errors of 1 run. */
	static final int MAX_ERRORS = 100;

	/** The most connectors that the checks ask for in 1 call. */
	private static final int CONNECTORS_OF_A_GROUP = 100;

	/**
	 * The most characters of the item names in all errors of 1 run together. After it, an error has fewer names or none,
	 * and no error is left out because of the names.
	 */
	private static final int MAX_ITEM_NAME_CHARACTERS = 10_000;

	private static final RunError OWNER_LOCKED = new RunError("owner-locked",
			"The owner of the workflow is locked or does not exist.");

	private static final String CONNECTOR_NOT_USABLE = "connector-not-usable";

	/** The 2 cases have 1 message, so that it does not show that the connector exists. */
	private static final String CONNECTOR_NOT_USABLE_MESSAGE = "No connector has the connector key of the node, or the"
			+ " owner of the workflow does not have the access level execute on the connector.";

	private static final String VALUES_MISSING = "values-missing";

	private static final String VALUES_MISSING_MESSAGE = "The connector of the node has no value for 1 or more required"
			+ " items.";

	private static final String GLOBAL_VARIABLE_NOT_USABLE = "global-variable-not-usable";

	/**
	 * The 3 cases have 1 message, so that it does not show that the global variable exists. The name is in it, because 2
	 * names in 1 text give 2 errors at the same place.
	 */
	private static final String GLOBAL_VARIABLE_NOT_USABLE_MESSAGE = "No global variable has the name %s, or the owner of"
			+ " the workflow does not have the access level execute on it, or its workflow limit does not have the"
			+ " workflow.";

	/** The reason of a run whose data is above {@link JobMessageSeal#MAX_DATA_BYTES}. */
	static final RunError DATA_TOO_LARGE = new RunError("job-message-too-large",
			"The data of the run is too large. The limit is " + JobMessageSeal.MAX_DATA_BYTES / (1024 * 1024) + " MB.");

	private final ResourceAccess access;

	private final RunConnectors connectors;

	private final RunGlobalVariables globalVariables;

	RunChecks(ResourceAccess access, RunConnectors connectors, RunGlobalVariables globalVariables) {
		this.access = access;
		this.connectors = connectors;
		this.globalVariables = globalVariables;
	}

	/**
	 * @param workflow the last saved version of the workflow
	 * @return the connectors and the global variables of the nodes and the global proxy for the raw request nodes, or
	 *         {@value #MAX_ERRORS} errors or less: the reason about the owner first, then those of the connectors, in the
	 *         order of {@link WorkflowForStart#connectors}, and then those of the global variables, in the order of
	 *         {@link WorkflowForStart#globalVariables}; only {@link #DATA_TOO_LARGE} when the data is above the limit and
	 *         there is no other error
	 * @throws IllegalStateException when a stored ACL entry or the stored proxy of a connector, an item of its invoker, a
	 *                               stored ACL entry or the stored value of a global variable, or the global proxy is
	 *                               unreadable
	 */
	RunCheckResult check(WorkflowForStart workflow) {
		RunOwner owner = access.readRunOwner(workflow.ownerId());
		List<RunError> errors = new ArrayList<>();
		if (owner.locked()) {
			errors.add(OWNER_LOCKED);
		}
		Map<String, Set<String>> operations = workflow.connectors()
			.stream()
			.collect(Collectors.groupingBy(ConnectorUse::connector,
					Collectors.mapping(ConnectorUse::operation, Collectors.toSet())));
		var run = new RunGathering(owner, operations, JobMessageSeal.MAX_DATA_BYTES);
		Map<String, RunConnector> connectorsOfTheRun = examineConnectors(run, workflow.connectors(), errors);
		Map<String, RunGlobalVariable> variablesOfTheRun = examineGlobalVariables(run, owner, workflow, errors);
		if (errors.isEmpty() && (hasOneOf(RunConnector.AboveLimit.class, connectorsOfTheRun)
				|| hasOneOf(RunGlobalVariable.AboveLimit.class, variablesOfTheRun))) {
			errors.add(DATA_TOO_LARGE);
		}
		if (!errors.isEmpty()) {
			return RunCheckResult.failed(errors);
		}
		ProxyForRun globalProxy = workflow.hasRawRequest() ? connectors.globalProxyForRun(run).orElse(null) : null;
		return new RunCheckResult(errors, onlyOf(RunConnector.Usable.class, connectorsOfTheRun),
				onlyOf(RunGlobalVariable.Usable.class, variablesOfTheRun), globalProxy);
	}

	/**
	 * Asks 1 time for each connector, because many nodes can have the same one.
	 *
	 * @param errors gets the errors of the nodes
	 * @return the result of each connector of the nodes before the last permitted error, by connector key
	 */
	private Map<String, RunConnector> examineConnectors(RunGathering run, List<ConnectorUse> uses,
			List<RunError> errors) {
		List<String> keys = uses.stream().map(ConnectorUse::connector).distinct().toList();
		Map<String, RunConnector> found = new HashMap<>();
		for (ConnectorUse use : uses) {
			if (errors.size() >= MAX_ERRORS) {
				break;
			}
			if (!found.containsKey(use.connector())) {
				// The keys have the order of the nodes, so the first key without a result is the one of this node.
				List<String> group = keys.subList(found.size(),
						Math.min(found.size() + CONNECTORS_OF_A_GROUP, keys.size()));
				found.putAll(connectors.findForRun(run, group, freeItemNameCharacters(errors)));
			}
			switch (found.get(use.connector())) {
				case RunConnector.NotUsable _ -> errors.add(new RunError(CONNECTOR_NOT_USABLE,
						CONNECTOR_NOT_USABLE_MESSAGE, use.alias(), use.path(), List.of()));
				case RunConnector.ValuesMissing connector -> errors.add(new RunError(VALUES_MISSING,
						VALUES_MISSING_MESSAGE, use.alias(), use.path(),
						connector.cutTo(freeItemNameCharacters(errors)).missing()));
				case RunConnector.Usable _, RunConnector.AboveLimit _ -> {
					// No error at the node: the limit gives 1 error for the full run.
				}
			}
		}
		return found;
	}

	/**
	 * Asks 1 time for all global variables: the answer to a name without data is small, and the data has a limit.
	 *
	 * @param run    the state of this turn after its connectors, which gives the rest of the limit of the data
	 * @param errors gets the errors of the references
	 * @return the result of each global variable, by its name; empty when the connectors gave the last permitted error
	 */
	private Map<String, RunGlobalVariable> examineGlobalVariables(RunGathering run, RunOwner owner,
			WorkflowForStart workflow, List<RunError> errors) {
		List<String> names = workflow.globalVariables().stream().map(GlobalVariableReference::name).distinct().toList();
		if (names.isEmpty() || errors.size() >= MAX_ERRORS) {
			return Map.of();
		}
		Map<String, RunGlobalVariable> found = globalVariables.findForRun(owner, workflow.workflow().key(), names,
				run.freeBytes());
		workflow.globalVariables()
			.stream()
			.filter(reference -> found.get(reference.name()) instanceof RunGlobalVariable.NotUsable)
			.limit(MAX_ERRORS - errors.size())
			.map(reference -> new RunError(GLOBAL_VARIABLE_NOT_USABLE,
					GLOBAL_VARIABLE_NOT_USABLE_MESSAGE.formatted(reference.name()), reference.alias(), reference.path(),
					List.of()))
			.toList()
			.forEach(errors::add);
		return found;
	}

	private static boolean hasOneOf(Class<?> type, Map<String, ?> results) {
		return results.values().stream().anyMatch(type::isInstance);
	}

	private static <T> Map<String, T> onlyOf(Class<T> type, Map<String, ? super T> results) {
		Map<String, T> found = new HashMap<>();
		results.forEach((name, result) -> {
			if (type.isInstance(result)) {
				found.put(name, type.cast(result));
			}
		});
		return found;
	}

	/** The number of characters that the item names of the next errors can still have together. */
	private static int freeItemNameCharacters(List<RunError> errors) {
		return MAX_ITEM_NAME_CHARACTERS
				- errors.stream().flatMap(error -> error.missing().stream()).mapToInt(String::length).sum();
	}

}
