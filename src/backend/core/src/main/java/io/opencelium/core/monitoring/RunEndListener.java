package io.opencelium.core.monitoring;

/**
 * Learns that the end of a run is in the database, so the run does not hold the next run of its workflow any more. The
 * report of the engine comes before this write. The feature that gives the turns implements this contract, because the run
 * records use no feature above them.
 */
public interface RunEndListener {

	/** The call comes on the thread of the write, so it must return at once. */
	void endIsStored();

}
