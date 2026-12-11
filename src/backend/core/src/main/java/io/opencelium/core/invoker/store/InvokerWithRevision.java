package io.opencelium.core.invoker.store;

import io.opencelium.common.invoker.Invoker;

/**
 * The model of a stored invoker together with the revision number of the stored invoker that the model comes from, so
 * that a caller that shows the invoker also tells which version of it the caller shows. The text of the value shows no
 * model, because a log line can show it and the model holds each value of the file, which can be a credential.
 *
 * @param invoker  the invoker model
 * @param revision the revision number of the stored invoker: 1 at the first upload, and each replace adds 1
 */
public record InvokerWithRevision(Invoker invoker, long revision) {

	@Override
	public String toString() {
		return "InvokerWithRevision[revision=" + revision + "]";
	}

}
