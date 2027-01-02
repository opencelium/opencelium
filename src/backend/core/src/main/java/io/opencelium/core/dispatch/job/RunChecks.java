package io.opencelium.core.dispatch.job;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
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
import io.opencelium.core.workflow.OpenPlace;
import io.opencelium.core.workflow.WorkflowForStart;

@Service
class RunChecks {

	static final int MAX_ERRORS = 100;

	private static final int CONNECTORS_OF_A_GROUP = 100;

	/** For all errors of a run together, so that a run record always has space in a document of the database. */
	private static final int MAX_ITEM_NAME_CHARACTERS = 10_000;

	private static final RunError OWNER_LOCKED = new RunError("owner-locked",
			"The owner of the workflow is locked or does not exist.");

	private static final String CONNECTOR_NOT_USABLE = "connector-not-usable";

	/** 1 message for the 2 cases, so that it does not show that the connector exists. */
	private static final String CONNECTOR_NOT_USABLE_MESSAGE = "No connector has the connector key of the node, or the"
			+ " owner of the workflow does not have the access level execute on the connector.";

	private static final String VALUES_MISSING = "values-missing";

	private static final String VALUES_MISSING_MESSAGE = "The connector of the node has no value for 1 or more required"
			+ " items.";

	private static final String GLOBAL_VARIABLE_NOT_USABLE = "global-variable-not-usable";

	/**
	 * 1 message for the 3 cases, so that it does not show that the global variable exists. The name is in it, because 2
	 * names in 1 text give 2 errors at the same place.
	 */
	private static final String GLOBAL_VARIABLE_NOT_USABLE_MESSAGE = "No global variable has the name %s, or the owner of"
			+ " the workflow does not have the access level execute on it, or its workflow limit does not have the"
			+ " workflow.";

	/** 1 message for all causes, for the same reason. */
	private static final String CONNECTOR_REFERENCE_NOT_USABLE_MESSAGE = "The connector of the node cannot use %s in"
			+ " %s. The global variable is unknown, the owner of the connector does not have the access level execute"
			+ " on it, or the reference breaks another rule.";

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
	 * The access levels of the owner count, whoever starts the run. The result has the data for the job message too:
	 * data that core reads after the checks would have no check.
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
		examineOpenPlaces(workflow.openPlaces(), errors);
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

	private Map<String, RunConnector> examineConnectors(RunGathering run, List<ConnectorUse> uses,
			List<RunError> errors) {
		List<String> keys = uses.stream().map(ConnectorUse::connector).distinct().toList();
		Map<String, RunConnector> found = new HashMap<>();
		int freeItemNameCharacters = MAX_ITEM_NAME_CHARACTERS;
		for (ConnectorUse use : uses) {
			if (errors.size() >= MAX_ERRORS) {
				break;
			}
			if (!found.containsKey(use.connector())) {
				// The keys have the order of the nodes, so the first key without a result is the one of this node.
				List<String> group = keys.subList(found.size(),
						Math.min(found.size() + CONNECTORS_OF_A_GROUP, keys.size()));
				found.putAll(connectors.findForRun(run, group, freeItemNameCharacters));
			}
			switch (found.get(use.connector())) {
				case RunConnector.NotUsable _ -> errors.add(new RunError(CONNECTOR_NOT_USABLE,
						CONNECTOR_NOT_USABLE_MESSAGE, use.alias(), use.path(), List.of()));
				case RunConnector.ValuesMissing connector -> {
					List<String> missing = connector.cutTo(freeItemNameCharacters).missing();
					freeItemNameCharacters -= missing.stream().mapToInt(String::length).sum();
					errors.add(new RunError(VALUES_MISSING, VALUES_MISSING_MESSAGE, use.alias(), use.path(), missing));
				}
				case RunConnector.GlobalVariableNotUsable connector -> {
					RunConnector.GlobalVariableNotUsable shown = connector.cutTo(freeItemNameCharacters);
					freeItemNameCharacters -= shown.item() == null ? 0 : shown.item().length();
					errors.add(new RunError(GLOBAL_VARIABLE_NOT_USABLE, messageOf(shown.item(), shown.name()),
							use.alias(), use.path(), List.of()));
				}
				case RunConnector.Usable _, RunConnector.AboveLimit _ -> {
					// No error at the node: the limit gives 1 error for the full run.
				}
			}
		}
		return found;
	}

	private static String messageOf(@Nullable String item, @Nullable String globalVariable) {
		return CONNECTOR_REFERENCE_NOT_USABLE_MESSAGE.formatted(
				globalVariable == null ? "a global variable" : "the global variable " + globalVariable,
				item == null ? "1 of its items" : "its item " + item);
	}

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

	/**
	 * Also an open place that the run possibly does not reach: an external system must not get only a part of the data.
	 */
	private static void examineOpenPlaces(List<OpenPlace> openPlaces, List<RunError> errors) {
		openPlaces.stream()
			.limit(MAX_ERRORS - errors.size())
			.map(place -> new RunError(OpenPlace.CODE, place.message(), place.alias(), place.path(), place.cause(),
					place.repair()))
			.forEach(errors::add);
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

}
