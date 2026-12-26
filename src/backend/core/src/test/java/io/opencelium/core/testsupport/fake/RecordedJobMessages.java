package io.opencelium.core.testsupport.fake;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.config.BeanPostProcessor;

import io.opencelium.common.transport.JobMessageTransport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stands between core and each transport of the application. It records the bytes that core gives the transport, and then
 * the transport gets them: as they are, or with a change that a test sets. It also records each stop of a run after the
 * transport got it. A test class declares it as a bean:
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
 */
public final class RecordedJobMessages implements BeanPostProcessor {

	private final List<byte[]> ofCore = new CopyOnWriteArrayList<>();

	private final List<String> stops = new CopyOnWriteArrayList<>();

	private volatile UnaryOperator<byte[]> change = UnaryOperator.identity();

	/** Forgets each job message and each stop, and gives the next job messages to the transport without a change. */
	public void reset() {
		ofCore.clear();
		stops.clear();
		change = UnaryOperator.identity();
	}

	/** @param change makes the bytes that the transport gets from the bytes of core */
	public void changeEach(UnaryOperator<byte[]> change) {
		this.change = change;
	}

	/** @return the bytes that core made, in the order of the starts, without the change */
	public List<byte[]> all() {
		return List.copyOf(ofCore);
	}

	/** @return the bytes of the only start since the last reset */
	public byte[] single() {
		assertThat(ofCore).as("the job messages that core gave the transport").hasSize(1);
		return ofCore.getFirst();
	}

	/** @return the run ID of each stop that the transport got, in the order of the calls */
	public List<String> stops() {
		return List.copyOf(stops);
	}

	@Override
	public Object postProcessAfterInitialization(Object bean, String beanName) {
		if (!(bean instanceof JobMessageTransport transport)) {
			return bean;
		}
		return new RecordingTransport(transport);
	}

	private final class RecordingTransport implements JobMessageTransport {

		private final JobMessageTransport transport;

		RecordingTransport(JobMessageTransport transport) {
			this.transport = transport;
		}

		@Override
		public void send(byte[] jobMessage) {
			ofCore.add(jobMessage.clone());
			transport.send(change.apply(jobMessage.clone()));
		}

		@Override
		public void stop(String run) {
			transport.stop(run);
			stops.add(run);
		}

	}

}
