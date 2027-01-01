package io.opencelium.core.testsupport.fake;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.JobMessageTransport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * A transport to an engine that never gets a message. So each run waits, also after its turn, and no engine reports the end
 * of a run after its stop. The fake records the run ID of each job message and each stop, so that a test sees what core
 * gives the transport.
 */
public final class SilentTransport implements JobMessageTransport {

	private static final Duration LONGEST_TURN = Duration.ofSeconds(5);

	private final List<String> runs = new CopyOnWriteArrayList<>();

	private final List<String> stops = new CopyOnWriteArrayList<>();

	@Override
	public void send(byte[] jobMessage) {
		JobMessageStart.readFrom(jobMessage).map(JobMessageStart::run).ifPresent(runs::add);
	}

	@Override
	public void stop(String run) {
		stops.add(run);
	}

	@Override
	public void confirmEnd(String run) {
		// The engine behind this transport has no data of a run.
	}

	/**
	 * Waits until core gave the job message of the run, which comes after the response of the start. The run had its turn
	 * then, and core does nothing more for it.
	 */
	public void awaitTheJobMessageOf(String run) {
		await().atMost(LONGEST_TURN)
			.untilAsserted(() -> assertThat(runs).as("the runs whose job message core gave the transport").contains(run));
	}

	/** @return the run ID of each stop, in the order of the calls */
	public List<String> stops() {
		return List.copyOf(stops);
	}

}
