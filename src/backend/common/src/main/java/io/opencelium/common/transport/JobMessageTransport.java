package io.opencelium.common.transport;

/**
 * The way of the messages of a run from core to an engine: its job message, and then its stop. Each kind of transport is 1
 * implementation.
 */
public interface JobMessageTransport {

	/**
	 * Gives the bytes of 1 job message to 1 engine, 1 time. The engine reports a refused job message through
	 * {@link RunReports}, so no result of this call shows it.
	 *
	 * @param jobMessage the complete bytes: compressed, encrypted and signed
	 */
	void send(byte[] jobMessage);

	/**
	 * Gives the stop of 1 run by an OpenCelium user to the engine that has the run. The call does not wait for the end of the
	 * run, which the engine reports through {@link RunReports}. A stop of a run that no engine has, or not any more, has no
	 * effect.
	 *
	 * @param run the run ID of a job message that {@link #send} got before
	 */
	void stop(String run);

}
