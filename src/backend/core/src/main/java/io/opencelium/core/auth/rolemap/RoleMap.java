package io.opencelium.core.auth.rolemap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.settings.SettingList.ItemField;

public record RoleMap(List<Item> items) {

	public static final String FIELD = "role-map";

	public static final String GROUP = "group";

	public static final String ROLE = "role";

	public static final int MAX_ITEMS = 50;

	private static final int MAX_TEXT = 1024;

	public RoleMap {
		items = List.copyOf(items);
	}

	public static ItemField field(String exampleGroup) {
		return ItemField.subItemList(FIELD, List.of(GROUP, ROLE), 1, MAX_TEXT, 1, MAX_ITEMS)
			.asOptional()
			.withExample(List.of(Map.of(GROUP, exampleGroup, ROLE, Roles.ADMIN)));
	}

	/**
	 * An entry that is not valid gives no item, so it gives no role. A map without an item counts as no role mapping:
	 * an OpenCelium user that exists then keeps the roles that it has, also ADMIN.
	 */
	public static RoleMap of(Object value) {
		List<Item> items = new ArrayList<>();
		if (value instanceof List<?> entries) {
			for (Object entry : entries) {
				if (entry instanceof Map<?, ?> fields && fields.get(GROUP) instanceof String group
						&& fields.get(ROLE) instanceof String role && Roles.ALL.contains(role)) {
					items.add(new Item(group, role));
				}
			}
		}
		return new RoleMap(items);
	}

	public static boolean isValid(Object value, Predicate<String> groupRule) {
		return value instanceof List<?> entries && !entries.isEmpty() && entries.stream()
			.allMatch(entry -> entry instanceof Map<?, ?> fields && fields.get(GROUP) instanceof String group
					&& groupRule.test(group) && fields.get(ROLE) instanceof String role && Roles.ALL.contains(role));
	}

	public Set<String> rolesOf(Collection<String> groups, BiPredicate<String, String> sameGroup) {
		Set<String> roles = new LinkedHashSet<>();
		for (Item item : items) {
			if (groups.stream().anyMatch(group -> sameGroup.test(group, item.group()))) {
				roles.add(item.role());
			}
		}
		if (roles.isEmpty()) {
			roles.add(Roles.MEMBER);
		}
		return Set.copyOf(roles);
	}

	public record Item(String group, String role) {

	}

}
