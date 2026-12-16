package io.opencelium.core.invoker.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

/**
 * The parts of a stored invoker that a connector test needs, and the revision number of the stored invoker that they
 * come from: the items of the config, the authentication steps, the test operation, and no other operation. The text of
 * the value shows no part of the invoker, because a log line can show it and the parts hold each value of the file,
 * which can be a credential.
 *
 * @param config         the items of the config in the order of the invoker
 * @param authentication the authentication steps in the order of the invoker; empty when the invoker has none
 * @param test           the test operation; {@code null} when the invoker names no test operation
 * @param revision       the revision number of the stored invoker
 */
public record InvokerTestSource(List<ConfigItem> config, List<Operation> authentication, Operation test,
		long revision) {

	public InvokerTestSource {
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
	}

	/** @return the paths of the stored fields that {@link #of} reads */
	static String[] fields() {
		return InvokerStorageMapping.testSourceFields();
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @return the parts of the invoker for a connector test
	 */
	static InvokerTestSource of(Document fields) {
		return InvokerStorageMapping.toTestSource(fields);
	}

	@Override
	public String toString() {
		return "InvokerTestSource[items=" + config.size() + ", steps=" + authentication.size() + ", revision="
				+ revision + "]";
	}

}
