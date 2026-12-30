package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;

import io.opencelium.common.invoker.ConfigItem;

record NewAddress(List<String> accepted, boolean waits) {

	static NewAddress of(List<String> accepted, List<String> requestUrls, List<ConfigItem> config,
			Map<String, String> textsBefore, Map<String, String> textsAfter) {
		throw new UnsupportedOperationException();
	}

}
