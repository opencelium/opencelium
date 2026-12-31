package io.opencelium.common.invoker;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The names of the components, also in the records in it, are the fields of the JSON form in the API, so they must not
 * change. {@code null} is a part that the file does not have, and an empty list is an element without children.
 */
public record Invoker(int formatVersion, String name, String description, String hint, String license,
		List<String> tags, List<ConfigItem> config, List<Operation> authentication,
		@Nullable List<RefusalRule> tooManyRequests, String test, List<Operation> operations) {

	public Invoker {
		tags = ModelSupport.copyOf(tags);
		config = ModelSupport.copyOf(config);
		authentication = ModelSupport.copyOf(authentication);
		operations = ModelSupport.copyOf(operations);
	}

	public Invoker(int formatVersion, String name, String description, String hint, String license, List<String> tags,
			List<ConfigItem> config, List<Operation> authentication, String test, List<Operation> operations) {
		this(formatVersion, name, description, hint, license, tags, config, authentication, null, test, operations);
	}

}
