package io.opencelium.execution.heartbeat;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.KeyId;
import io.opencelium.execution.secrets.CorePublicKeyCheck;

/// The public key of the first core that sent one. Each person with the broker login can send another one later.
public final class KeptCoreKey {

	private static final Log log = LogFactory.getLog(KeptCoreKey.class);

	private final WorkerStateFile state;

	private volatile Runnable afterTheFirstKey = () -> {
	};

	private @Nullable String ignoredCoreId;

	private boolean failing;

	public KeptCoreKey(WorkerStateFile state) {
		this.state = state;
	}

	/// Gets each message for this worker, before any check. Catches each failure, because the reader of the messages must
	/// not stop.
	public synchronized void read(byte[] message) {
		try {
			CorePublicKeyCheck.publicKeyIn(message).ifPresent(this::keepOrIgnore);
		}
		catch (RuntimeException | Error failure) {
			if (!failing) {
				failing = true;
				// Only the class, as for each failure at a message of the broker.
				log.warn("The worker could not keep the public key of a core because of an exception of the class "
						+ failure.getClass().getName() + ". Core sends it again.");
			}
		}
	}

	/// `null` while the worker keeps no public key.
	@Nullable String coreId() {
		byte[] key = state.coreKey();
		return key == null ? null : KeyId.of(key);
	}

	/// The action runs when the worker keeps its first public key.
	void whenKept(Runnable action) {
		afterTheFirstKey = action;
	}

	private void keepOrIgnore(byte[] key) {
		if (state.keepFirstCoreKey(key)) {
			failing = false;
			afterTheFirstKey.run();
			return;
		}
		String otherId = KeyId.of(key);
		// The other core sends its key after each heartbeat, so 1 warning for each key in sequence is enough.
		if (!otherId.equals(coreId()) && !otherId.equals(ignoredCoreId)) {
			ignoredCoreId = otherId;
			log.warn("The worker ignores the public key of the core with the ID " + otherId + ", because it keeps the one"
					+ " of the core with the ID " + coreId() + ". To connect the worker to another installation, give it a"
					+ " new data directory.");
		}
	}

}
