package io.opencelium.core.testsupport.fake;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.config.BeanPostProcessor;

import io.opencelium.common.transport.JobMessageTransport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stands between core and each transport of the application. It records the bytes that core gives the transport, and then
 * the transport gets them: as they are, or with a change that a test sets. A test class declares it as a bean:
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

	private volatile UnaryOperator<byte[]> change = UnaryOperator.identity();

	/** Forgets each job message, and gives the next ones to the transport without a change. */
	public void reset() {
		ofCore.clear();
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

	@Override
	public Object postProcessAfterInitialization(Object bean, String beanName) {
		if (!(bean instanceof JobMessageTransport transport)) {
			return bean;
		}
		return (JobMessageTransport) jobMessage -> {
			ofCore.add(jobMessage.clone());
			transport.send(change.apply(jobMessage.clone()));
		};
	}

}
