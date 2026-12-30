package io.opencelium.core.connector.runs;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.connector.variables.ReferenceValues;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.execution.secrets.RunSecretCipher;

@NamedInterface(name = "runs", propagate = false)
public final class RunGathering {

	private final RunOwner owner;

	private final Map<String, Set<String>> operationIds;

	private long freeBytes;

	private Optional<ProxyForRun> globalProxy;

	private @Nullable ReferenceValues referenceValues;

	/** A set of {@code operationIds} has {@code null} for a node that names no operation. */
	public RunGathering(RunOwner owner, Map<String, Set<String>> operationIds, long maxBytes) {
		this.owner = owner;
		this.operationIds = new HashMap<>(operationIds);
		this.freeBytes = maxBytes;
	}

	RunOwner owner() {
		return owner;
	}

	Set<String> connectorKeys() {
		return Collections.unmodifiableSet(operationIds.keySet());
	}

	Set<String> operationIdsOf(String connectorKey) {
		return operationIds.get(connectorKey);
	}

	/** 1 read for the whole run: a change of the setting in between must not give 1 run 2 global proxies. */
	Optional<ProxyForRun> globalProxy(Supplier<Optional<ProxyForRun>> read) {
		if (globalProxy == null) {
			globalProxy = read.get();
		}
		return globalProxy;
	}

	/** 1 read for the whole run: a change of a global variable in between must not give 1 run 2 values of it. */
	ReferenceValues referenceValues(Supplier<ReferenceValues> read) {
		if (referenceValues == null) {
			referenceValues = read.get();
		}
		return referenceValues;
	}

	/** For the value of a global variable, which stays in memory until each connector of the run has its values. */
	boolean takes(String value) {
		if (freeBytes >= 0) {
			freeBytes -= JobMessageForm.EXTRA_BYTES_IN_MEMORY + value.length();
		}
		return freeBytes >= 0;
	}

	boolean takes(RunConnector.Usable connector) {
		if (freeBytes >= 0) {
			freeBytes -= JobMessageForm.sizeOf(connector.data(), connector.operations().values())
					+ JobMessageForm.EXTRA_BYTES_IN_MEMORY * (connector.data().acceptedAddresses().size()
							+ connector.data().publicValues().size())
					+ sizeOfSecrets(connector);
		}
		return freeBytes >= 0;
	}

	/** For data that core did not make, because it is larger than the rest: no smaller data can come after it. */
	void takesNoMore() {
		freeBytes = -1;
	}

	/** The connectors and the global variables of a run have 1 limit together. Below 0 after the limit. */
	public long freeBytes() {
		return freeBytes;
	}

	/**
	 * Core decrypts a secret only after all checks, so a secret of the secret storage counts with the shortest
	 * ciphertext here. The encryption counts the real one.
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
