package io.opencelium.core.connector.runs;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.execution.secrets.RunSecretCipher;

/**
 * The state of 1 start of a run while {@link RunConnectors} gathers the data of its connectors, in 1 call or in several
 * ones. It gives each connector and the raw request nodes the same global proxy, and it counts the data. It is for 1 start
 * and for 1 thread.
 */
@NamedInterface(name = "runs", propagate = false)
public final class RunGathering {

	private final RunOwner owner;

	private final Map<String, Set<String>> operationIds;

	private long freeBytes;

	/** {@code null} until a connector or a raw request node needs it. */
	private Optional<ProxyForRun> globalProxy;

	/**
	 * @param owner        the owner of the workflow, as the access control read it for this run
	 * @param operationIds the IDs of the operations that the nodes with a connector name, by connector key; {@code null} in
	 *                     a set stands for a node that names none
	 * @param maxBytes     the most bytes that the data of the run can have as JSON; the connectors count first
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
	Optional<ProxyForRun> globalProxy(Supplier<Optional<ProxyForRun>> read) {
		if (globalProxy == null) {
			globalProxy = read.get();
		}
		return globalProxy;
	}

	/**
	 * Counts the data as the job message has it: the authentication steps of an invoker again for each connector. An accepted
	 * address, a public value and a secret count {@value JobMessageForm#EXTRA_BYTES_IN_MEMORY} bytes more, because they need
	 * more memory than their text.
	 *
	 * @return {@code false} for the connector that goes above the limit and for each later one, so that core keeps no more
	 *         data than the limit
	 */
	boolean takes(RunConnector.Usable connector) {
		if (freeBytes >= 0) {
			freeBytes -= JobMessageForm.sizeOf(connector.data(), connector.operations().values())
					+ JobMessageForm.EXTRA_BYTES_IN_MEMORY * (connector.data().acceptedAddresses().size()
							+ connector.data().publicValues().size())
					+ sizeOfSecrets(connector);
		}
		return freeBytes >= 0;
	}

	/**
	 * The rest of the limit of this start. The connectors and the other data of the run have 1 limit together, so the caller
	 * gives this rest to the part that gathers the other data.
	 *
	 * @return the number of bytes that are still free; below 0 after a connector went above the limit
	 */
	public long freeBytes() {
		return freeBytes;
	}

	/**
	 * Core decrypts a secret only after all checks, so a secret of the secret storage counts with the shortest ciphertext.
	 * The encryption counts the real ones.
	 */
	private static long sizeOfSecrets(RunConnector.Usable connector) {
		long size = connector.proxyPassword() == null ? 0
				: JobMessageForm.EXTRA_BYTES_IN_MEMORY + RunSecretCipher.lengthOf(0);
		for (String item : connector.secrets().keySet()) {
			size += JobMessageForm.EXTRA_BYTES_IN_MEMORY + item.length() + RunSecretCipher.lengthOf(0);
		}
		for (Map.Entry<String, String> secret : connector.secretTexts().entrySet()) {
			size += JobMessageForm.EXTRA_BYTES_IN_MEMORY + secret.getKey().length()
					+ RunSecretCipher.lengthOf(secret.getValue().length());
		}
		return size;
	}

}
