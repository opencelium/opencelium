package io.opencelium.execution.transport;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.execution.engine.intake.RunIntake;

/**
 * The transport for an engine in the same process as core. It gives the engine the bytes that a broker would give it, so a
 * job message that cannot go through a broker does not work here either. The call ends after the run intake opened the job
 * message, so the report of a refused job message and the report of a run that comes too late come on the thread of the call.
 * Each other report comes on the thread of the run, also after the end of the call. The engine knows the run at the end of
 * the call, so a later stop finds it.
 */
public final class LocalTransport implements JobMessageTransport {

	private final RunIntake intake;

	/** @param intake the run intake of the engine in this process */
	public LocalTransport(RunIntake intake) {
		this.intake = intake;
	}

	@Override
	public void send(byte[] jobMessage) {
		intake.start(jobMessage);
	}

	@Override
	public void stop(String run) {
		intake.stop(run);
	}

}
