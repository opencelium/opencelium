package io.opencelium.common.connector;

import java.util.Map;
import java.util.Set;

/**
 * The values of step items that 1 connector keeps between its requests: the connector session. A value of a step item
 * with a lifetime is kept until the end of that lifetime, and a request that finds a valid kept value sends no
 * authentication step for it.
 * <p>
 * The object is for 1 connector, so a caller that has the object needs no key of the connector. The caller of a request
 * gives it to the code that sends the authentication steps, because that code runs in the engine, which has no
 * database and no secret storage: the implementation of the application that keeps the values gives the object, and
 * an application without such an implementation uses {@link #none()}. For the nodes of 1 run, the engine has its own
 * implementation, which keeps the values in the memory. The implementation is called on the thread of the caller, so it
 * keeps the context of that thread, for example the current tenant.
 * <p>
 * A value of the steps never stays when the request that uses it does not go out. When a step cannot go out, the send
 * calls {@link Keep#drop()}, and nothing is kept. When the request after the steps does not go out or its send fails with
 * an exception, and when a value makes a step incorrect, the code that sent the steps calls {@link #end()}. It also calls
 * {@link #end()} when a request that used a kept value got the status code 401, because the external system no longer
 * accepts that value, and then asks for the valid values again.
 */
public interface KeptValues {

	/**
	 * Gives the valid kept values of the named items to the send, and keeps the values that the send gives to its
	 * {@link Keep}. The send is the only code that sends the authentication steps of the request, so an implementation
	 * can let 1 send at a time run for 1 connector, and a send that starts later finds the values that the earlier send
	 * kept: the implementation takes the valid values from the stored connector session after any wait. An
	 * implementation can limit that wait; a send that gets no turn in that time runs anyway, and it can then send a step
	 * that another send sends too. When the thread is interrupted during the wait, the implementation throws an unchecked
	 * exception and does not run the send. The request that follows the steps is not part of the send, so no request waits
	 * for its response inside this call.
	 *
	 * @param items the names of the step items with a lifetime that the request can use; the implementation gives no
	 *              value of another item
	 * @param send  sends the authentication steps that the valid kept values do not make unnecessary
	 * @param <T>   what the send gives back
	 * @return what the send gives back, after the implementation kept the values that the send gave to its
	 *         {@link Keep}, also when a later step of the send failed, because a step that succeeded gave a valid
	 *         value. The implementation keeps nothing when the send called {@link Keep#drop()} and when it throws an
	 *         exception; the exception then goes on.
	 */
	<T> T use(Set<String> items, Send<T> send);

	/**
	 * Ends the connector session that the last call of {@link #use} left as the stored one: the connector session that
	 * this call wrote, or else the one whose valid values this call gave to the send. The caller ends it when the request
	 * that follows the steps does not go out (it has no address, or a value makes it incorrect) or its send fails with an
	 * exception, when a value makes a step incorrect, because a valid kept value can be that value, and when a request
	 * that used a valid kept value got the status code 401. The implementation removes that connector session and its
	 * secrets, only while it is still the stored one; a connector session that another writer wrote since stays as it
	 * is. It does nothing when the last call gave no valid value and wrote none, and when {@link #use} was not called.
	 */
	void end();

	/**
	 * Gives no kept value and keeps none, for an application without an implementation of the kept values: the send
	 * runs at once and each value that it gives is dropped.
	 *
	 * @return the object that gives and keeps nothing
	 */
	static KeptValues none() {
		return new KeptValues() {

			@Override
			public <T> T use(Set<String> items, Send<T> send) {
				return send.send(Map.of(), new Keep() {

					@Override
					public void value(String item, String value, int lifetimeSeconds) {
					}

					@Override
					public void drop() {
					}

				});
			}

			@Override
			public void end() {
			}

		};
	}

	/**
	 * The code that sends the authentication steps of a request.
	 *
	 * @param <T> what the send gives back to its caller
	 */
	@FunctionalInterface
	interface Send<T> {

		/**
		 * @param kept the valid kept values by item name; only items that {@link KeptValues#use} named
		 * @param keep takes each value that a sent step gave to an item with a lifetime
		 * @return what the caller of {@link KeptValues#use} gets
		 */
		T send(Map<String, String> kept, Keep keep);

	}

	/** Takes the values that a sent step gave, for the implementation to keep. */
	interface Keep {

		/**
		 * Takes a value. The send calls it as soon as the full response of the step is there, because the lifetime of the
		 * value starts at that time. A call after {@link #drop()} changes nothing.
		 *
		 * @param item            the name of the step item
		 * @param value           the value that the response of the step gave to the item
		 * @param lifetimeSeconds the number of seconds from now that the value stays valid, from 1 to 2147483647
		 */
		void value(String item, String value, int lifetimeSeconds);

		/**
		 * Drops each value that the send gave until now, and each value that it gives later: the send calls it when a step
		 * cannot go out, for example when a step value moves the address of that step, so that no request shows that the
		 * external system accepts the values.
		 */
		void drop();

	}

}
