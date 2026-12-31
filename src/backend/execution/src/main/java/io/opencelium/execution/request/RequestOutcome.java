package io.opencelium.execution.request;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.InvokerPath;

/**
 * {@code statusCode} is the one of the external system: it is {@code null} with the reason {@link Reason#PROXY}, also
 * when the proxy gave one. With another reason it can be there, for example when the body did not come in full.
 */
public record RequestOutcome(Reason reason, Integer statusCode, Map<InvokerPath, String> values,
		@Nullable TooManyRequests refusal) {

	public RequestOutcome {
		// Not Map.copyOf: a person can choose many paths with 1 hash code, and only a HashMap stays fast then.
		values = Collections.unmodifiableMap(new HashMap<>(values));
	}

	public RequestOutcome(Reason reason, Integer statusCode, Map<InvokerPath, String> values) {
		this(reason, statusCode, values, null);
	}

	public RequestOutcome(Reason reason, Integer statusCode) {
		this(reason, statusCode, Map.of());
	}

	/** Without the values, which can be credentials: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RequestOutcome[reason=" + reason + ", statusCode=" + statusCode + ", values=" + values.size() + "]";
	}

	public enum Reason {

		INCORRECT_VALUE,

		PROXY,

		NO_CONNECTION,

		TLS,

		STATUS_CODE,

		TIMEOUT,

		TOO_LARGE,

		ERROR_CONDITION,

		NO_VALUE

	}

}
