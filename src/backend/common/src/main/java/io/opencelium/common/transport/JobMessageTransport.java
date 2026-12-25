package io.opencelium.common.transport;

/** The way of a job message from core to an engine. Each kind of transport is 1 implementation. */
public interface JobMessageTransport {

	/**
	 * Gives the bytes of 1 job message to 1 engine, 1 time. The engine reports a refused job message through
	 * {@link RunReports}, so no result of this call shows it.
	 *
	 * @param jobMessage the complete bytes: compressed, encrypted and signed
	 */
	void send(byte[] jobMessage);

}
