package io.opencelium.core.connector.shared;

import io.opencelium.execution.request.HeldSizes;

/**
 * The most that 1 connector test can hold in the memory while it waits for the external system. Core does several tests
 * at the same time, and all of them must have room beside the other requests of core. A normal invoker is far below these
 * sizes.
 */
public final class ConnectorTestSizes {

	/** 1 MB for the request, 2 MB for a response body that core reads, and 1,048,576 characters for the values. */
	public static final HeldSizes HELD = new HeldSizes(1_048_576, 2 * 1_048_576, 1_048_576);

	private ConnectorTestSizes() {
	}

}
