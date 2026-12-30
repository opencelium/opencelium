package io.opencelium.core.connector.runs;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.ConnectorData;

/**
 * The reasons why a run cannot use a connector hold no value and no connector name: each OpenCelium user who can read
 * the run record sees them.
 */
@NamedInterface(name = "runs", propagate = false)
public sealed interface RunConnector {

	/**
	 * {@code data} has no secret: the caller must encrypt the 3 last components for it. A value of {@code secretTexts}
	 * was public when the connector got it, and is a secret now.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record Usable(ConnectorData data, Map<String, Operation> operations, Map<String, SecretReference> secrets,
			Map<String, String> secretTexts, SecretReference proxyPassword) implements RunConnector {

		public Usable {
			// Not Map.copyOf: it is very slow with many names of 1 hash code, which an OpenCelium user can choose.
			operations = Collections.unmodifiableMap(new HashMap<>(operations));
			secrets = Collections.unmodifiableMap(new HashMap<>(secrets));
			secretTexts = Collections.unmodifiableMap(new HashMap<>(secretTexts));
		}

		/** Only the counts: a log line can show this text, and a text can be a credential or an address. */
		@Override
		public String toString() {
			return "Usable[data=" + data + ", operations=" + operations.size() + ", secrets=" + secrets.size()
					+ ", secretTexts=" + secretTexts.size() + "]";
		}

	}

	@NamedInterface(name = "runs", propagate = false)
	record AboveLimit() implements RunConnector {

	}

	/** The result must not tell an unknown connector key from a connector without {@code execute}. */
	@NamedInterface(name = "runs", propagate = false)
	record NotUsable() implements RunConnector {

	}

	/**
	 * {@code item} is {@code null} when {@link #cutTo} left out the item name, and {@code name} is {@code null} for an
	 * incorrect reference, which has no correct name.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record GlobalVariableNotUsable(@Nullable String item, @Nullable String name) implements RunConnector {

		public GlobalVariableNotUsable cutTo(int maxCharacters) {
			return item == null || item.length() <= maxCharacters ? this : new GlobalVariableNotUsable(null, name);
		}

	}

	/**
	 * {@code missing} can be shorter than the real list and also empty, because {@link #cutTo} limits the characters.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record ValuesMissing(List<String> missing) implements RunConnector {

		public ValuesMissing {
			missing = List.copyOf(missing);
		}

		public ValuesMissing cutTo(int maxCharacters) {
			int names = 0;
			int free = maxCharacters;
			while (names < missing.size() && missing.get(names).length() <= free) {
				free -= missing.get(names).length();
				names++;
			}
			return new ValuesMissing(missing.subList(0, names));
		}

	}

}
