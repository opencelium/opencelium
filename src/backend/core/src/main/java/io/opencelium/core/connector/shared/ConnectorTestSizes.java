package io.opencelium.core.connector.shared;

import io.opencelium.execution.request.HeldSizes;

public final class ConnectorTestSizes {

	/**
	 * Core does several tests at the same time, and each can hold this much while it waits for the external system: the
	 * request, a response body that core reads, and the values.
	 */
	public static final HeldSizes HELD = new HeldSizes(1_048_576, 2 * 1_048_576, 1_048_576);

	private ConnectorTestSizes() {
	}

}
