package io.opencelium.execution.authentication;

import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.StepItemValues;

/**
 * The request that a run of the authentication steps sends last: the operation of a connector test, or the request of a
 * node. The run knows only the items that it needs, its address, and what its answer means for the values of the steps.
 *
 * @param <R> what the request gives to the caller of the run
 */
public interface LastRequest<R> {

	/** @return the name of each item that a placeholder of the request names; the run sends the steps of these items */
	Set<String> itemNames();

	/** @return the address of the request from the public values of the connector alone; empty when it has none */
	Optional<RequestAddress> address();

	/**
	 * Makes the request from the values of the items and sends it 1 time. A request that its values make incorrect is not
	 * sent, and the result tells the cause. The run calls this operation after the steps, and only when the address of each
	 * request is an accepted address.
	 *
	 * @param stepValues the value of each step item that the request can need
	 */
	Result<R> send(StepItemValues stepValues);

	/**
	 * The result of 1 send.
	 *
	 * @param value  what the request gives to the caller of the run
	 * @param answer what the answer of the external system means for the values of the steps
	 */
	record Result<R>(R value, Answer answer) {

	}

	/** What the answer of the external system means for the values of the steps. */
	enum Answer {

		/** The request did not go out, so nothing shows that the values are correct. */
		NOT_SENT,

		/** The status code 401: the external system does not accept the values. */
		UNAUTHORIZED,

		/** Each other end of a request that went out. */
		OTHER;

		private static final int UNAUTHORIZED_STATUS_CODE = 401;

		/**
		 * @param reason     the reason of a request that went out; {@code null} for a successful one
		 * @param statusCode the status code of its response; {@code null} when the status line did not come
		 */
		public static Answer of(RequestOutcome.Reason reason, Integer statusCode) {
			return reason == RequestOutcome.Reason.STATUS_CODE && statusCode != null
					&& statusCode == UNAUTHORIZED_STATUS_CODE ? UNAUTHORIZED : OTHER;
		}

	}

}
