package io.opencelium.core.user.directory;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.user.store.ManagedUsers;
import io.opencelium.core.user.store.NamedUser;

@Service
final class ShortUserListService {

	private static final Comparator<NamedUser> BY_USERNAME = Comparator
		.comparing(NamedUser::username, String.CASE_INSENSITIVE_ORDER)
		.thenComparing(NamedUser::username);

	private final ManagedUsers users;

	private final SubjectIconService icons;

	ShortUserListService(ManagedUsers users, SubjectIconService icons) {
		this.users = users;
		this.icons = icons;
	}

	List<ShortUser> list() {
		List<NamedUser> named = users.readNamed();
		Map<String, String> fingerprints = icons.fingerprintsOf(IconKind.USERS,
				named.stream().map(NamedUser::id).toList());
		return named.stream()
			.sorted(BY_USERNAME)
			.map(user -> new ShortUser(user.id(), user.username(), fingerprints.get(user.id())))
			.toList();
	}

}
