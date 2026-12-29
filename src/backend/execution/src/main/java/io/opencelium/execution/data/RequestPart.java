package io.opencelium.execution.data;

/** 1 part of the request of a node, for example its body, as the node made it from the values of the run. */
public sealed interface RequestPart {

	/** The request does not have the part. */
	record None() implements RequestPart {

	}

	/** The part has a content. */
	record Content(Object value) implements RequestPart {

		/** No value: it can be a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "Content[]";
		}

	}

	/**
	 * The part got the value of a secret global variable, for example in the text <code>Bearer {#global.token}</code> of a
	 * header. The engine gives only this mark and no content, so the run cannot keep the plaintext.
	 */
	record Secret() implements RequestPart {

	}

}
