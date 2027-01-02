package io.opencelium.common.transport;

import org.jspecify.annotations.Nullable;

/// The core ID names the core whose public key the worker keeps. It is `null` while the worker keeps none.
public record Heartbeat(String name, String version, WorkerPublicKeys publicKeys, long number,
		@Nullable String coreId) {

	public Heartbeat(String name, String version, WorkerPublicKeys publicKeys, long number) {
		this(name, version, publicKeys, number, null);
	}

}
