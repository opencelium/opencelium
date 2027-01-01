package io.opencelium.core.monitoring;

public interface RunEndListener {

	/** The call comes on the thread of the write, so it must not wait for MongoDB or for the network. */
	void endIsStored(String run);

}
