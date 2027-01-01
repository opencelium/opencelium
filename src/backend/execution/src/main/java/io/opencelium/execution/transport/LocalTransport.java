package io.opencelium.execution.transport;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.execution.engine.intake.RunIntake;

/**
 * Gives the engine the sealed bytes and not the object, so that a job message that cannot go through a broker does not
 * work here either.
 */
public final class LocalTransport implements JobMessageTransport {

	private final RunIntake intake;

	public LocalTransport(RunIntake intake) {
		this.intake = intake;
	}

	/** The engine can already report on this thread, before the end of the call. */
	@Override
	public void send(byte[] jobMessage) {
		intake.start(jobMessage);
	}

	@Override
	public void stop(String run) {
		intake.stop(run);
	}

	@Override
	public void confirmEnd(String run) {
		throw new UnsupportedOperationException();
	}

}
