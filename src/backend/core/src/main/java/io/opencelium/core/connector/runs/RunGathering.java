package io.opencelium.core.connector.runs;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.core.authz.RunOwner;

/**
 * The state of 1 start of a run while {@link RunConnectors} gathers the data of its connectors, in 1 call or in several
 * ones. It gives each connector the same global proxy, and it counts the data. It is for 1 start and for 1 thread.
 */
@NamedInterface(name = "runs", propagate = false)
public final class RunGathering {

	private static final long BYTES_OF_AN_ENTRY = 100;

	private final RunOwner owner;

	private final Map<String, Set<String>> operationIds;

	private long freeBytes;

	/** {@code null} until a connector needs it. */
	private Optional<ProxyData> globalProxy;

	/**
	 * @param owner        the owner of the workflow, as the access control read it for this run
	 * @param operationIds the IDs of the operations that the nodes with a connector name, by connector key; {@code null} in
	 *                     a set stands for a node that names none
	 * @param maxBytes     the most bytes that the data of all connectors can have together as JSON
	 */
	public RunGathering(RunOwner owner, Map<String, Set<String>> operationIds, long maxBytes) {
		this.owner = owner;
		this.operationIds = new HashMap<>(operationIds);
		this.freeBytes = maxBytes;
	}

	RunOwner owner() {
		return owner;
	}

	Set<String> operationIdsOf(String connectorKey) {
		return operationIds.get(connectorKey);
	}

	/** @param read reads the global proxy, only at the first call for this start */
	Optional<ProxyData> globalProxy(Supplier<Optional<ProxyData>> read) {
		if (globalProxy == null) {
			globalProxy = read.get();
		}
		return globalProxy;
	}

	/**
	 * Counts the data as the job message has it: the authentication steps of an invoker again for each connector. An accepted
	 * address and a public value count {@value #BYTES_OF_AN_ENTRY} bytes more, because they need more memory than their text.
	 *
	 * @return {@code false} for the connector that goes above the limit and for each later one, so that core keeps no more
	 *         data than the limit
	 */
	boolean takes(RunConnector.Usable connector) {
		if (freeBytes >= 0) {
			freeBytes -= JobMessageForm.sizeOf(connector.data(), connector.operations().values()) + BYTES_OF_AN_ENTRY
					* (connector.data().acceptedAddresses().size() + connector.data().publicValues().size());
		}
		return freeBytes >= 0;
	}

}
