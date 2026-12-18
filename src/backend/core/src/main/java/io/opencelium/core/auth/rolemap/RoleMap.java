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

/**
 * The role map of an LDAP configuration or of an OIDC provider: pairs of a group and a role. It gives the roles of a
 * person from the groups of the person. The LDAP login and the OIDC login share it, and each gives its own comparison
 * of 2 groups.
 * <p>
 * The role map is an optional field of an item of a setting, a list of sub-items with the text fields {@value #GROUP}
 * and {@value #ROLE}. The form of the field, and the rule for a valid role map, are here, so that both settings refuse
 * the same faults.
 *
 * @param items the pairs of the role map, in the order of the setting
 */
public record RoleMap(List<Item> items) {

	/** The name of the field of the role map in an item of a setting. */
	public static final String FIELD = "role-map";

	/** The name of the field of the group in an item of the role map. */
	public static final String GROUP = "group";

	/** The name of the field of the role in an item of the role map. */
	public static final String ROLE = "role";

	/** The most items of a role map. */
	public static final int MAX_ITEMS = 50;

	/** The most characters of the group and of the role of an item: a DN of an LDAP directory fits. */
	private static final int MAX_TEXT = 1024;

	public RoleMap {
		items = List.copyOf(items);
	}

	/**
	 * The field of the role map for the list of an LDAP configuration or of an OIDC provider: an optional list of 1 to
	 * {@value #MAX_ITEMS} items.
	 *
	 * @param exampleGroup a group of the example, which the template of the settings API shows with the role
	 *                     {@code ADMIN}
	 * @return the field
	 */
	public static ItemField field(String exampleGroup) {
		return ItemField.subItemList(FIELD, List.of(GROUP, ROLE), 1, MAX_TEXT, 1, MAX_ITEMS)
			.asOptional()
			.withExample(List.of(Map.of(GROUP, exampleGroup, ROLE, Roles.ADMIN)));
	}

	/**
	 * The role map of the value of a stored item. A value that is not a list, and an entry that has no text for the
	 * group, no text for the role, or another role than {@code ADMIN} or {@code MEMBER}, gives no item: the stored value
	 * passed the rule at its save, and a value that does not fit gives fewer roles and never more.
	 *
	 * @param value the value of the field {@value #FIELD} of an item, or {@code null} when the item has none
	 * @return the role map; without items when the item has none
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

	/**
	 * The rule for a valid role map in a change: the value is a list of at least 1 item, each item has a group that the
	 * rule of the caller accepts and the role {@code ADMIN} or {@code MEMBER}.
	 *
	 * @param value     the value of the field {@value #FIELD} of an item of a change
	 * @param groupRule the rule of the caller for the group of an item, for example that it is a DN
	 * @return {@code true} when the value is a valid role map
	 */
	public static boolean isValid(Object value, Predicate<String> groupRule) {
		return value instanceof List<?> entries && !entries.isEmpty() && entries.stream()
			.allMatch(entry -> entry instanceof Map<?, ?> fields && fields.get(GROUP) instanceof String group
					&& groupRule.test(group) && fields.get(ROLE) instanceof String role && Roles.ALL.contains(role));
	}

	/**
	 * The roles of a person from its groups: the role of each item whose group is a group of the person. A person
	 * without a mapped group, also a person without a group, gets only the role {@code MEMBER}.
	 *
	 * @param groups    the groups of the person
	 * @param sameGroup tells whether a group of the person, the first argument, and the group of an item, the second
	 *                  argument, are the same group
	 * @return the roles of the person, never empty
	 */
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

	/**
	 * 1 pair of the role map.
	 *
	 * @param group the group of the LDAP directory or of the IdP
	 * @param role  the role that the group gives, {@code ADMIN} or {@code MEMBER}
	 */
	public record Item(String group, String role) {

	}

}
