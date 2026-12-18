package io.opencelium.core.user.directory;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.tenant.NoCurrentTenantException;
import io.opencelium.core.user.store.NamedUser;
import io.opencelium.core.user.store.UsernameReader;

/**
 * The short user list of the share screens: the user ID, the username and the icon fingerprint of each OpenCelium user
 * of the current tenant. The list has no field for the email, the roles or the lock state, so a screen that lets an
 * OpenCelium user pick another one cannot show more of the others than their names and icons.
 */
@Service
final class ShortUserListService {

	/** The usernames without a difference between upper case and lower case; the case-sensitive order breaks a tie. */
	private static final Comparator<NamedUser> BY_USERNAME = Comparator
		.comparing(NamedUser::username, String.CASE_INSENSITIVE_ORDER)
		.thenComparing(NamedUser::username);

	private final UsernameReader usernames;

	private final SubjectIconService icons;

	ShortUserListService(UsernameReader usernames, SubjectIconService icons) {
		this.usernames = usernames;
		this.icons = icons;
	}

	/**
	 * Reads the OpenCelium users of the current tenant with 1 query, and their icon fingerprints with 1 more. Each caller
	 * sees each OpenCelium user of the tenant, also a locked one and one without a password.
	 *
	 * @return 1 item for each OpenCelium user of the current tenant, sorted by username for the screens; the order is
	 *         not part of the contract of the endpoint
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	List<ShortUser> list() {
		List<NamedUser> users = usernames.readAll();
		Map<String, String> fingerprints = icons.fingerprintsOf(IconKind.USERS,
				users.stream().map(NamedUser::id).toList());
		return users.stream()
			.sorted(BY_USERNAME)
			.map(user -> new ShortUser(user.id(), user.username(), fingerprints.get(user.id())))
			.toList();
	}

}
