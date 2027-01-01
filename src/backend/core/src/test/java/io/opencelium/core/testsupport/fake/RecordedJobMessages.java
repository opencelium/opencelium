package io.opencelium.core.testsupport.fake;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.config.BeanPostProcessor;

import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.JobMessageTransport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Stands between core and each transport of the application. It records the bytes that core gives the transport, and then
 * the transport gets them: as they are, or with a change that a test sets. It also records each stop of a run after the
 * transport got it, and each confirmation of the end of a run before the transport gets it. A test class declares it as a
 * bean:
 * <pre>
 * &#64;TestConfiguration(proxyBeanMethods = false)
 * static class RecordTheJobMessages {
 *
 *     &#64;Bean
 *     static RecordedJobMessages recordedJobMessages() {
 *         return new RecordedJobMessages();
 *     }
 *
 * }
 * </pre>
 * Core makes the job message of a run after the response of its start. So {@link #single} and {@link #awaitTheOneOf} wait
 * for it, and the other methods give the state of the moment.
 * <p>
 * A test can also hold each job message. The thread of core that gives it then waits, and with it the turn of the run.
 */
public final class RecordedJobMessages implements BeanPostProcessor {

	/** The checks and the job message of a workflow with some megabytes need a part of this time. */
	private static final Duration LONGEST_TURN = Duration.ofSeconds(10);

	/** Longer than each test class that holds a job message, and it ends, so that a failed test does not hang. */
	private static final Duration LONGEST_HOLD = Duration.ofMinutes(5);

	private final List<byte[]> ofCore = new CopyOnWriteArrayList<>();

	/** The run ID of each job message that the transport took completely. */
	private final List<String> taken = new CopyOnWriteArrayList<>();

	private final List<String> stops = new CopyOnWriteArrayList<>();

	private final List<String> confirmations = new CopyOnWriteArrayList<>();

	private final AtomicInteger held = new AtomicInteger();

	private volatile UnaryOperator<byte[]> change = UnaryOperator.identity();

	private volatile Consumer<String> atEachConfirmation = _ -> {
	};

	/** Closed while a test holds the job messages. */
	private volatile CountDownLatch gate = new CountDownLatch(0);

	/**
	 * Forgets each job message, each stop and each confirmation, lets each held job message go on, and gives the next ones
	 * to the transport without a change.
	 */
	public void reset() {
		ofCore.clear();
		taken.clear();
		stops.clear();
		confirmations.clear();
		change = UnaryOperator.identity();
		atEachConfirmation = _ -> {
		};
		letGo();
	}

	/** @param change makes the bytes that the transport gets from the bytes of core */
	public void changeEach(UnaryOperator<byte[]> change) {
		this.change = change;
	}

	/** Holds each job message from now on, until {@link #letGo} or {@link #reset}. */
	public void hold() {
		gate = new CountDownLatch(1);
	}

	/** Lets each held job message go on to the transport, and holds no later one. Returns when no job message waits. */
	public void letGo() {
		gate.countDown();
		await().atMost(LONGEST_TURN).until(() -> held.get() == 0);
	}

	/** @return the number of the job messages that wait for {@link #letGo} now */
	public int held() {
		return held.get();
	}

	/** @return the bytes that core made until now, in the order of the turns, without the change */
	public List<byte[]> all() {
		return List.copyOf(ofCore);
	}

	/** @return the bytes of the only job message since the last reset, after the transport took it */
	public byte[] single() {
		await().atMost(LONGEST_TURN)
			.untilAsserted(() -> assertThat(taken).as("the runs whose job message the transport took").isNotEmpty());
		assertThat(ofCore).as("the job messages that core gave the transport").hasSize(1);
		return ofCore.getFirst();
	}

	/**
	 * Waits until the transport took the job message of the run. Core did its work for the turn of the run then: the checks
	 * found no error, and the engine or the change of the test did what it does with the job message.
	 *
	 * @return the bytes that core made
	 */
	public byte[] awaitTheOneOf(String run) {
		await().atMost(LONGEST_TURN)
			.untilAsserted(() -> assertThat(taken).as("the runs whose job message the transport took").contains(run));
		return ofCore.stream().filter(jobMessage -> run.equals(runOf(jobMessage))).findFirst().orElseThrow();
	}

	/** @return the run ID of each job message until now, also of the held ones, in the order of the turns */
	public List<String> runs() {
		return ofCore.stream().map(RecordedJobMessages::runOf).toList();
	}

	/** @return the number of the job messages of the run until now, also of the held ones */
	public long numberOf(String run) {
		return ofCore.stream().filter(jobMessage -> run.equals(runOf(jobMessage))).count();
	}

	/** @return the run ID of each stop that the transport got, in the order of the calls */
	public List<String> stops() {
		return List.copyOf(stops);
	}

	/** The run ID of each confirmation, in the order of the calls, also when the read of the test at it failed. */
	public List<String> confirmations() {
		return List.copyOf(confirmations);
	}

	/**
	 * Reads at each confirmation from now on, before the transport gets it. The map has the results by run ID. Each read is on
	 * another thread, because the thread of the confirmation can have a current tenant.
	 */
	public Map<String, List<Object>> readAtEachConfirmation(Function<String, Object> read) {
		Map<String, List<Object>> results = new ConcurrentHashMap<>();
		atEachConfirmation = run -> {
			Object result = CompletableFuture.supplyAsync(() -> read.apply(run)).join();
			results.computeIfAbsent(run, _ -> new CopyOnWriteArrayList<>()).add(result);
		};
		return results;
	}

	@Override
	public Object postProcessAfterInitialization(Object bean, String beanName) {
		if (!(bean instanceof JobMessageTransport transport)) {
			return bean;
		}
		return new RecordingTransport(transport);
	}

	/** The bytes of core always name their run. */
	private static String runOf(byte[] jobMessage) {
		return JobMessageStart.readFrom(jobMessage).orElseThrow().run();
	}

	private void awaitTheGate() {
		held.incrementAndGet();
		try {
			assertThat(gate.await(LONGEST_HOLD.toSeconds(), TimeUnit.SECONDS)).as("the end of the hold").isTrue();
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException("The held job message was interrupted.", interrupted);
		}
		finally {
			held.decrementAndGet();
		}
	}

	private final class RecordingTransport implements JobMessageTransport {

		private final JobMessageTransport transport;

		RecordingTransport(JobMessageTransport transport) {
			this.transport = transport;
		}

		@Override
		public void send(byte[] jobMessage) {
			ofCore.add(jobMessage.clone());
			awaitTheGate();
			transport.send(change.apply(jobMessage.clone()));
			taken.add(runOf(jobMessage));
		}

		@Override
		public void stop(String run) {
			transport.stop(run);
			stops.add(run);
		}

		@Override
		public void confirmEnd(String run) {
			confirmations.add(run);
			atEachConfirmation.accept(run);
			transport.confirmEnd(run);
		}

	}

}
