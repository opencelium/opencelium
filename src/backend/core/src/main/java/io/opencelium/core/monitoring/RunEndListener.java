package io.opencelium.core.monitoring;

public interface RunEndListener {

	/** The call comes on the thread of the write, so it must return at once. */
	void endIsStored();

}
