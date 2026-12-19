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

/**
 * The DN rules for the groups of an LDAP directory: the form of a DN, and the comparison of the DN of a group that the
 * group search finds with the DN of a group of the role map. The comparison decides which person gets a role, so it
 * is strict.
 * <p>
 * 2 DNs are the same group when they have the same number of RDNs and each RDN has the same attribute types with the
 * same values. The whitespace around a comma, the form of an escaped character, for example {@code \,} and {@code \2c},
 * and the order of the values of a multi-valued RDN make no difference. Upper case and lower case make a difference
 * only for the ASCII letters A to Z, in an attribute type and in a value. Each other character must be equal: the case
 * conversion of Java turns letters like the dotless i (U+0131) and the Kelvin sign (U+212A) into ASCII letters, and an
 * LDAP server keeps them apart from those letters, so a group with such a letter in its name must not be a mapped
 * group. A value with {@code #} and hexadecimal digits is binary, and it is equal to another only byte for byte.
 */
final class GroupDns {

	private static final HexFormat HEX = HexFormat.of();

	private GroupDns() {
	}

	/**
	 * Whether the text is a DN: it has at least 1 RDN, and each RDN has at least 1 attribute with its value, with the
	 * escapes and the values of binary form of RFC 4514. The empty DN of the root entry is no DN of a group or of a
	 * group search base.
	 *
	 * @param text a text, for example the group search base or a group of the role map
	 * @return {@code true} when the text is a DN; never an exception, and no message that holds the text
	 */
	static boolean isDn(String text) {
		return normalized(text) != null;
	}

	/**
	 * Whether the 2 DNs name the same entry, as the description of the class says. A text that is not a DN names no
	 * entry, so it is the same group as no other text and as itself; the comparison throws no exception for it.
	 *
	 * @param groupDn  the DN of a group that the group search found
	 * @param mappedDn the DN of a group of the role map
	 * @return {@code true} when both texts are DNs of the same entry
	 */
	static boolean sameGroup(String groupDn, String mappedDn) {
		List<Set<Pair>> group = normalized(groupDn);
		List<Set<Pair>> mapped = normalized(mappedDn);
		return group != null && mapped != null && group.equals(mapped);
	}

	/**
	 * The DN as the list of its RDNs, each RDN as the set of its pairs of an attribute type and a value in the form for
	 * the comparison.
	 *
	 * @return the RDNs, or {@code null} when the text is no DN
	 */
	private static List<Set<Pair>> normalized(String text) {
		if (text == null) {
			return null;
		}
		try {
			LdapName name = new LdapName(text);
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
			// No cause and no message: both can hold the text, and a DN names a person or a group.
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

	/**
	 * The value in the form for the comparison: a text after the unescape, with the ASCII letters in lower case, or the
	 * hexadecimal form of the bytes of a binary value. The 2 forms have a different first character, so a text never
	 * equals a binary value.
	 */
	private static String valueOf(Object value) {
		if (value instanceof byte[] bytes) {
			return "b" + HEX.formatHex(bytes);
		}
		return "s" + asciiLowerCase(String.valueOf(value));
	}

	/** The text with the letters A to Z in lower case and each other character as it is. */
	private static String asciiLowerCase(String text) {
		StringBuilder folded = new StringBuilder(text.length());
		for (int index = 0; index < text.length(); index++) {
			char character = text.charAt(index);
			folded.append(character >= 'A' && character <= 'Z' ? (char) (character + ('a' - 'A')) : character);
		}
		return folded.toString();
	}

	/** 1 attribute type with 1 value of an RDN, both in the form for the comparison. */
	private record Pair(String type, String value) {

	}

}
