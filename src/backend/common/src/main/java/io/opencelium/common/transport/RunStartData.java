package io.opencelium.common.transport;

import java.util.List;
import java.util.Map;

public record RunStartData(Map<String, List<String>> query, Map<String, List<String>> headers, String body) {

}
