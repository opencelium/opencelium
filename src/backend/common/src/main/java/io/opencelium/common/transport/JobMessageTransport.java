package io.opencelium.common.transport;

public interface JobMessageTransport {

	/**
	 * Must throw when no engine gets the job message, because core then fails the run; else core waits for a report.
	 * Must give it to 1 engine and only 1 time: the engine does not recognize a second delivery and would execute the
	 * run again.
	 */
	void send(byte[] jobMessage);

	/**
	 * Must not wait for the end of the run, and must do nothing for a run that the engine does not have. Core gives the
	 * stop of a run again and again until the run ends.
	 */
	void stop(String run);

	/**
	 * Only after the run record has the end state, because the engine then deletes the data of the run. Must do nothing
	 * for a run that the engine does not have.
	 */
	void confirmEnd(String run);

}
