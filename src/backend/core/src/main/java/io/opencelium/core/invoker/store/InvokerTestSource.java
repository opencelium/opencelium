package io.opencelium.core.invoker.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

public record InvokerTestSource(List<ConfigItem> config, List<Operation> authentication, Operation test,
		long revision) {

	public InvokerTestSource {
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
	}

	static String[] fields() {
		return InvokerStorageMapping.testSourceFields();
	}

	static InvokerTestSource of(Document fields) {
		return InvokerStorageMapping.toTestSource(fields);
	}

	/** Without the parts of the invoker: a log line can show this text, and the parts can hold a credential. */
	@Override
	public String toString() {
		return "InvokerTestSource[items=" + config.size() + ", steps=" + authentication.size() + ", revision="
				+ revision + "]";
	}

}
