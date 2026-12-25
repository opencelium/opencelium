package io.opencelium.core.dispatch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.connector.runs.RunConnectors;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.WorkflowForStart;

/**
 * The checks before a run. A run uses the access levels of the owner of the workflow, whoever starts it. An access
 * level, the owner and a connector can change after the save of the workflow, so the checks read the owner and each
 * connector of the nodes again at each start.
 * <p>
 * The checks look for all errors, also for the connectors of a locked owner and for a node that the run possibly does
 * not reach, so that 1 start shows as much as possible of what a person must repair. An error names a node, a place and
 * the names of items. It holds no value of a node or of a connector and no name of a connector, because each OpenCelium
 * user who can read the run record sees it.
 * <p>
 * A workflow can have thousands of nodes, and an invoker and the values of a connector can each have some megabytes. A
 * start needs little memory, because {@link RunConnectors} takes the items of 1 invoker and the values of 1 connector
 * at a time and gives back only the first names of the missing items, and because the checks ask for a limited number
 * of connectors at a time and end at the last permitted error. The item names of all errors together have a limit, so a
 * run record always has space in a document of the database.
 */
@Service
class RunChecks {

	/** The most errors of 1 run. */
	private static final int MAX_ERRORS = 100;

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

	private final ResourceAccess access;

	private final RunConnectors connectors;

	RunChecks(ResourceAccess access, RunConnectors connectors) {
		this.access = access;
		this.connectors = connectors;
	}

	/**
	 * @param workflow the last saved version of the workflow
	 * @return the reasons why the workflow cannot run now, {@value #MAX_ERRORS} or less: the reason about the owner first,
	 *         and then those of the nodes, in the order of {@link WorkflowForStart#connectors}; empty when it can run
	 * @throws IllegalStateException when a stored ACL entry of a connector or an item of its invoker is unreadable
	 */
	List<RunError> errorsOf(WorkflowForStart workflow) {
		RunOwner owner = access.readRunOwner(workflow.ownerId());
		List<RunError> errors = new ArrayList<>();
		if (owner.locked()) {
			errors.add(OWNER_LOCKED);
		}
		addErrorsOfTheConnectors(owner, workflow.connectors(), errors);
		return errors;
	}

	/** Asks 1 time for each connector, because many nodes can have the same one. */
	private void addErrorsOfTheConnectors(RunOwner owner, List<ConnectorUse> uses, List<RunError> errors) {
		List<String> keys = uses.stream().map(ConnectorUse::connector).distinct().toList();
		Map<String, RunConnector> found = new HashMap<>();
		for (ConnectorUse use : uses) {
			if (errors.size() >= MAX_ERRORS) {
				return;
			}
			if (!found.containsKey(use.connector())) {
				// The keys have the order of the nodes, so the first key without a result is the one of this node.
				List<String> group = keys.subList(found.size(),
						Math.min(found.size() + CONNECTORS_OF_A_GROUP, keys.size()));
				found.putAll(connectors.findForRun(owner, group, freeItemNameCharacters(errors)));
			}
			switch (found.get(use.connector())) {
				case RunConnector.Usable _ -> {
				}
				case RunConnector.NotUsable _ -> errors.add(new RunError(CONNECTOR_NOT_USABLE,
						CONNECTOR_NOT_USABLE_MESSAGE, use.alias(), use.path(), List.of()));
				case RunConnector.ValuesMissing connector -> errors.add(new RunError(VALUES_MISSING,
						VALUES_MISSING_MESSAGE, use.alias(), use.path(),
						connector.cutTo(freeItemNameCharacters(errors)).missing()));
			}
		}
	}

	/** The number of characters that the item names of the next errors can still have together. */
	private static int freeItemNameCharacters(List<RunError> errors) {
		return MAX_ITEM_NAME_CHARACTERS
				- errors.stream().flatMap(error -> error.missing().stream()).mapToInt(String::length).sum();
	}

}
