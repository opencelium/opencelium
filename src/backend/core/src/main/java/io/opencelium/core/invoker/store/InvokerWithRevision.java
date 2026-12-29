package io.opencelium.core.invoker.store;

import io.opencelium.common.invoker.Invoker;

public record InvokerWithRevision(Invoker invoker, long revision) {

	/** Without the model: a log line can show this text, and the model can hold a credential. */
	@Override
	public String toString() {
		return "InvokerWithRevision[revision=" + revision + "]";
	}

}
