package io.opencelium.common.invoker;

import java.util.List;

/**
 * An invoker: the description of the API of a system, as an invoker file gives it. The model of the invoker format has
 * 1 record for each element that becomes a JSON object, and the components of a record have the names of the JSON form.
 * A component is {@code null} when the file does not give the part: an optional attribute, an optional element, or a
 * list of child elements that is not in the file. A list element that is in the file but empty is an empty list.
 */
public record Invoker(int formatVersion, String name, String description, String hint, String license,
		List<String> tags, List<ConfigItem> config, List<Operation> authentication, String test,
		List<Operation> operations) {

	public Invoker {
		tags = ModelSupport.copyOf(tags);
		config = ModelSupport.copyOf(config);
		authentication = ModelSupport.copyOf(authentication);
		operations = ModelSupport.copyOf(operations);
	}

}
