package io.opencelium.common.invoker;

import org.jspecify.annotations.Nullable;

public record RefusalRule(String status, @Nullable String contains) {

}
