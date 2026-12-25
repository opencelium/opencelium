package io.opencelium.core.connector.test;

import io.opencelium.core.connector.shared.TestReason;

/**
 * 1 request of a connector test, in the order of the test: an authentication step or the test request. It holds no
 * value, no header and no body of the external system.
 *
 * @param kind       whether the request is an authentication step or the test request
 * @param id         the step ID, or the ID of the test operation
 * @param name       the name of the step or of the test operation; {@code null} when the invoker gives none
 * @param outcome    whether the request succeeded, failed, or was not sent because of a kept value
 * @param statusCode the status code of the response; {@code null} when no response came, for a request that core did not
 *                   send, and for a kept step
 * @param durationMs the time until the full response in milliseconds; {@code null} when no full response came, for a
 *                   request that core did not send, and for a kept step
 * @param reason     the reason of a failed request; {@code null} for the other outcomes
 * @param message    the fixed message of the reason; {@code null} for the other outcomes
 */
record TestStep(Kind kind, String id, String name, Outcome outcome, Integer statusCode, Long durationMs,
		TestReason reason, String message) {

	/** The kind of a request of the test. */
	enum Kind {

		/** An authentication step of the invoker. */
		STEP("step"),

		/** The test operation of the invoker. */
		TEST("test");

		private final String text;

		Kind(String text) {
			this.text = text;
		}

		/** @return the text of the kind in the API */
		String text() {
			return text;
		}

	}

	/** What happened to a request of the test. */
	enum Outcome {

		/** The request got a response that is no failure. */
		OK("ok"),

		/** The test did not send the step, because a kept value stands in for the values of its step items. */
		KEPT("kept"),

		/** The request failed with a reason, or core did not send it because a value makes it incorrect. */
		FAILED("failed");

		private final String text;

		Outcome(String text) {
			this.text = text;
		}

		/** @return the text of the outcome in the API */
		String text() {
			return text;
		}

	}

	/**
	 * Without the name and the message: the message can name the path of an error condition, which can hold a credential
	 * in a filter.
	 */
	@Override
	public String toString() {
		return "TestStep[kind=" + kind + ", id=" + id + ", outcome=" + outcome + ", statusCode=" + statusCode
				+ ", durationMs=" + durationMs + ", reason=" + reason + "]";
	}

}
