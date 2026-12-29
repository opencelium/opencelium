package io.opencelium.core.auth.ldap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;

final class GroupDns {

	private static final HexFormat HEX = HexFormat.of();

	private GroupDns() {
	}

	static boolean isDn(String text) {
		return normalized(text) != null;
	}

	static boolean sameGroup(String groupDn, String mappedDn) {
		List<Set<Pair>> group = normalized(groupDn);
		List<Set<Pair>> mapped = normalized(mappedDn);
		return group != null && mapped != null && group.equals(mapped);
	}

	private static List<Set<Pair>> normalized(String text) {
		if (text == null) {
			return null;
		}
		try {
			LdapName name = new LdapName(text);
			// The JDK reads an empty text as the DN of the root entry, which is no group.
			if (name.isEmpty()) {
				return null;
			}
			List<Set<Pair>> rdns = new ArrayList<>();
			for (Rdn rdn : name.getRdns()) {
				Set<Pair> pairs = pairsOf(rdn);
				if (pairs.isEmpty()) {
					return null;
				}
				rdns.add(pairs);
			}
			return rdns;
		}
		catch (NamingException | IllegalArgumentException ex) {
			// The JDK gives an IllegalArgumentException for a bad escape or a bad hexadecimal value.
			return null;
		}
	}

	private static Set<Pair> pairsOf(Rdn rdn) throws NamingException {
		Set<Pair> pairs = new HashSet<>();
		Attributes attributes = rdn.toAttributes();
		NamingEnumeration<? extends Attribute> types = attributes.getAll();
		while (types.hasMore()) {
			Attribute attribute = types.next();
			String type = asciiLowerCase(attribute.getID());
			NamingEnumeration<?> values = attribute.getAll();
			while (values.hasMore()) {
				pairs.add(new Pair(type, valueOf(values.next())));
			}
		}
		return pairs;
	}

	/** The first character keeps a text and a binary value apart. */
	private static String valueOf(Object value) {
		if (value instanceof byte[] bytes) {
			return "b" + HEX.formatHex(bytes);
		}
		return "s" + asciiLowerCase(String.valueOf(value));
	}

	/**
	 * Not {@code toLowerCase} and not {@code equalsIgnoreCase}: they make other letters equal to ASCII letters, for
	 * example the Kelvin sign (U+212A) to {@code k}. An LDAP server keeps them apart, and a group with such a letter
	 * must not give the role of another group.
	 */
	private static String asciiLowerCase(String text) {
		StringBuilder folded = new StringBuilder(text.length());
		for (int index = 0; index < text.length(); index++) {
			char character = text.charAt(index);
			folded.append(character >= 'A' && character <= 'Z' ? (char) (character + ('a' - 'A')) : character);
		}
		return folded.toString();
	}

	private record Pair(String type, String value) {

	}

}
