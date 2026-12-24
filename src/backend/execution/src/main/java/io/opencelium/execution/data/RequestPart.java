package io.opencelium.execution.data;

/** 1 part of the request of a node, for example its body, as the node made it from the values of the run. */
public sealed interface RequestPart {

	/** The request does not have the part. */
	record None() implements RequestPart {

	}

	/**
	 * The part has a content.
	 *
	 * @param value the JSON value of the part, as {@link io.opencelium.execution.ocel.ValueAnswer.Value} describes it. Each
	 *              reference and each expression in it has its value, and a placeholder outside an expression is its text,
	 *              for example <code>{token}</code>. The path and the query are objects with 1 value for each name. The
	 *              headers are an object with each header that the request sends, and each value in it is a text. A header
	 *              that the request does not send is not in the object.
	 */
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
