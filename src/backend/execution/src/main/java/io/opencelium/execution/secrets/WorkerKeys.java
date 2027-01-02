package io.opencelium.execution.secrets;

import io.opencelium.common.transport.WorkerPublicKeys;

public final class WorkerKeys {

	private WorkerKeys() {
	}

	static WorkerKeys generate() {
		throw new UnsupportedOperationException();
	}

	public WorkerPublicKeys publicKeys() {
		throw new UnsupportedOperationException();
	}

	public byte[] sign(byte[] bytes) {
		throw new UnsupportedOperationException();
	}

}
