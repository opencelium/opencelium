package io.opencelium.execution.node;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;

/// @param maxItems `null` for no limit
/// @param maxBytes `null` for no limit
public record NodeSplit(String list, @Nullable Integer maxItems, @Nullable Integer maxBytes, OnError onError,
		WhenEmpty whenEmpty) {

}
