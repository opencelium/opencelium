package io.opencelium.core.user;

import java.util.Collection;
import java.util.Map;

import org.springframework.modulith.NamedInterface;

/** Other features show the result to their users, so only the user ID and the username of a user belong here. */
@NamedInterface(name = "username-lookup", propagate = false)
public interface UsernameLookup {

	Map<String, String> usernamesOf(Collection<String> userIds);

	UserIdMatch userIdOf(String usernameOrEmail);

}
