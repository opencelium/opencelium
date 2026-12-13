package io.opencelium.core.invoker.store;

import io.opencelium.common.invoker.Invoker;

/**
 * The model of a stored invoker with its revision number and the fingerprint of its icon, for the read of 1 invoker.
 * The text of the value shows no model, because a log line can show it and the model holds each value of the file,
 * which can be a credential.
 *
 * @param invoker  the invoker model
 * @param revision the revision number of the stored invoker
 * @param icon     the fingerprint of the icon of the invoker, or {@code null} when the invoker has no icon
 */
record InvokerWithIcon(Invoker invoker, long revision, String icon) {

	@Override
	public String toString() {
		return "InvokerWithIcon[revision=" + revision + "]";
	}

}
