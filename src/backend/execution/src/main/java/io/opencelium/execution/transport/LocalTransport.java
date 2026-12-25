package io.opencelium.execution.transport;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.execution.engine.RunIntake;

/**
 * The transport for an engine in the same process as core. It gives the engine the bytes that a broker would give it, so a
 * job message that cannot go through a broker does not work here either. The call ends after the run intake examined the
 * job message, so the reports of the run intake come in the thread of the start.
 * <p>
 * No engine executes a run yet, so the run intake is the last step: an accepted run waits until its latest start time,
 * and the transport closes the key of the run at once. When an engine executes the run, the end of the run closes the key.
 */
public final class LocalTransport implements JobMessageTransport {

	private final RunIntake intake;

	/** @param intake the run intake of the engine in this process */
	public LocalTransport(RunIntake intake) {
		this.intake = intake;
	}

	@Override
	public void send(byte[] jobMessage) {
		intake.accept(jobMessage).ifPresent(accepted -> accepted.key().close());
	}

}
