package io.opencelium.core.share;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;

/** Each operation must ask the access control for {@code admin} of the sender, and must stay in the current tenant. */
public interface SharedResource {

	/** Empty for an unknown key and for no access: the caller must not tell the 2 cases apart. */
	Optional<StoredAcl> readAcl(UserPrincipal sender, String key);

	/**
	 * Must be 1 conditional update: it matches only when the stored list is equal to {@code expected}, also in its
	 * order, and the sender still has {@code admin}.
	 */
	boolean replaceAcl(UserPrincipal sender, String key, List<Document> expected, List<Document> entries);

	/** For a resource that does not run. */
	Set<AccessLevel> LEVELS_WITHOUT_EXECUTE = Set.of(AccessLevel.VIEW, AccessLevel.EDIT, AccessLevel.DELETE,
			AccessLevel.ADMIN);

	Set<AccessLevel> levels();

	String noun();

}
