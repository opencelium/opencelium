package io.opencelium.core.testsupport.fake;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.opencelium.common.transport.JobMessageTransport;

/**
 * A transport to an engine that never gets a message. So each run waits, and no engine reports the end of a run after its
 * stop. The fake records each stop, so that a test sees what core gives the transport.
 */
public final class SilentTransport implements JobMessageTransport {

	private final List<String> stops = new CopyOnWriteArrayList<>();

	@Override
	public void send(byte[] jobMessage) {
	}

	@Override
	public void stop(String run) {
		stops.add(run);
	}

	/** @return the run ID of each stop, in the order of the calls */
	public List<String> stops() {
		return List.copyOf(stops);
	}

}
