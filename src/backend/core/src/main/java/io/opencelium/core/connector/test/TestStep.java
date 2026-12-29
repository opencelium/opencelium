package io.opencelium.core.connector.test;

import io.opencelium.core.connector.shared.TestReason;

record TestStep(Kind kind, String id, String name, Outcome outcome, Integer statusCode, Long durationMs,
		TestReason reason, String message) {

	enum Kind {

		STEP("step"),

		TEST("test");

		private final String text;

		Kind(String text) {
			this.text = text;
		}

		String text() {
			return text;
		}

	}

	enum Outcome {

		OK("ok"),

		KEPT("kept"),

		FAILED("failed");

		private final String text;

		Outcome(String text) {
			this.text = text;
		}

		String text() {
			return text;
		}

	}

	/** Without the message: it can name a path, and the filter of a path can hold a credential. */
	@Override
	public String toString() {
		return "TestStep[kind=" + kind + ", id=" + id + ", outcome=" + outcome + ", statusCode=" + statusCode
				+ ", durationMs=" + durationMs + ", reason=" + reason + "]";
	}

}
