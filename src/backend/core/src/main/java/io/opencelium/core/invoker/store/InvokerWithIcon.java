package io.opencelium.core.invoker.store;

import io.opencelium.common.invoker.Invoker;

record InvokerWithIcon(Invoker invoker, long revision, String icon) {

	/** Without the model: a log line can show this text, and the model can hold a credential. */
	@Override
	public String toString() {
		return "InvokerWithIcon[revision=" + revision + "]";
	}

}
