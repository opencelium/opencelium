package io.opencelium.core.trigger.shared;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import io.opencelium.common.text.TerminalText;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.user.UsernameLookup;

@Component
public class WriteLogText {

	private final UsernameLookup users;

	WriteLogText(UsernameLookup users) {
		this.users = users;
	}

	/// Ask before the write: after it, a failed lookup would give an error for a write that core did.
	public String usernameOf(UserPrincipal user) {
		String userId = user.userId();
		return users.usernamesOf(Set.of(userId)).getOrDefault(userId, userId);
	}

	public static String ofAUser(String username, String done, String noun, Stream<String> keys,
			Stream<String> workflowKeys) {
		return of("The OpenCelium user " + username + " " + done, noun, keys, workflowKeys);
	}

	/// A username can come from an IdP or a directory, so a control character in it must not forge another log line.
	public static String of(String done, String noun, Stream<String> keys, Stream<String> workflowKeys) {
		return TerminalText.printable(done + " " + named(noun, keys) + " of " + named("workflow", workflowKeys) + ".");
	}

	private static String named(String noun, Stream<String> keys) {
		List<String> distinct = keys.distinct().toList();
		return "the " + noun + (distinct.size() == 1 ? " " : "s ") + String.join(", ", distinct);
	}

}
