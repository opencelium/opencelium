package io.opencelium.core.user;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "username-lookup", propagate = false)
public sealed interface UserIdMatch {

	@NamedInterface(name = "username-lookup", propagate = false)
	record Found(String userId) implements UserIdMatch {

	}

	@NamedInterface(name = "username-lookup", propagate = false)
	record Unknown() implements UserIdMatch {

	}

	@NamedInterface(name = "username-lookup", propagate = false)
	record Ambiguous() implements UserIdMatch {

	}

}
