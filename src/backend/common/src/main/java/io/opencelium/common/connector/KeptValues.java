package io.opencelium.common.connector;

import java.util.Map;
import java.util.Set;

public interface KeptValues {

	/**
	 * An implementation that keeps values must read them after its wait for another send, not before it. It must also
	 * keep the new values when a later step failed, but none after {@link Keep#drop} or an exception of the send.
	 */
	<T> T use(Set<String> items, Send<T> send);

	/**
	 * Call it after the status code 401 for a request with a kept value, when a value makes a step incorrect, and when
	 * the request after the steps does not go out or ends with an exception. It must end only the values that the last
	 * {@link #use} gave or kept, and nothing without such a call: another caller can keep later ones.
	 */
	void end();

	static KeptValues none() {
		return new KeptValues() {

			@Override
			public <T> T use(Set<String> items, Send<T> send) {
				return send.send(Map.of(), new Keep() {

					@Override
					public void value(String item, String value, int lifetimeSeconds) {
					}

					@Override
					public void drop() {
					}

				});
			}

			@Override
			public void end() {
			}

		};
	}

	/**
	 * Sends only the authentication steps: an implementation can hold the other sends of the connector until its end,
	 * so the request after the steps must not be in it.
	 */
	@FunctionalInterface
	interface Send<T> {

		T send(Map<String, String> kept, Keep keep);

	}

	interface Keep {

		/** Call it directly after the full response of the step, because the lifetime starts at this call. */
		void value(String item, String value, int lifetimeSeconds);

		/** Must also drop the later values of the send: no request shows that the external system accepts them. */
		void drop();

	}

}
