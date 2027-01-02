package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.OpenPlaceCause;

/// The lines of a comment that name the node of each old color, because an OpenCelium user does not know these colors.
/// 1 object is for 1 old template file.
final class NodeLines {

	private final Map<String, String> aliasesByColor = new HashMap<>();

	/// By identity: a converted value names no color, and equal values can come from different old parts.
	private final Map<Object, Object> oldPartsByValue = new IdentityHashMap<>();

	/// The texts of 1 field binding are read 1 time: it can have very many of them, and targets in very many steps.
	private final Map<OldFieldBinding, List<String>> linesByBinding = new IdentityHashMap<>();

	NodeLines(List<OldStep> steps, Aliases aliases) {
		OldSteps.methodsByColor(steps).forEach((color, method) -> {
			String alias = aliases.ofMethod(method);
			// The line of a very long color would keep the lines after it out of a short code: each stop script would
			// read them for nothing, and the size limit would not stop the file.
			boolean isShort = color.length() <= OldReference.MAX_CHARACTERS_OF_A_SHORT_REFERENCE;
			if (isShort && alias != null && RequestConversion.givesMethodAndUrl(method.request())) {
				aliasesByColor.put(color, alias);
			}
		});
	}

	/// 1 line for each known color in the texts and the names of an old part, in the order of the part.
	Set<String> of(@Nullable Object oldPart) {
		Set<String> lines = new LinkedHashSet<>();
		addLines(oldPart, lines);
		return lines;
	}

	/// A stop script in the place of a value. A save can still remove it, so its old part is kept.
	Map<String, Object> stopScript(OpenPlaceCause cause, @Nullable String oldText, @Nullable Object oldPart) {
		return keep(StopScript.field(cause, oldText, of(oldPart)), oldPart);
	}

	/// Keeps the old part of a converted value, for a stop script that takes the place of this value later.
	<T> T keep(T converted, @Nullable Object oldPart) {
		// A text without a color gives no line, and a file can have millions of values.
		if (oldPart != null && !(oldPart instanceof String text && OldReference.colorsIn(text).findAny().isEmpty())) {
			oldPartsByValue.put(converted, oldPart);
		}
		return converted;
	}

	/// The old parts of a converted value and of the values in it. A name in it can be an old text too.
	List<Object> oldPartsIn(@Nullable Object converted) {
		List<Object> oldParts = new ArrayList<>();
		addOldParts(converted, oldParts);
		return oldParts;
	}

	private void addOldParts(@Nullable Object converted, List<Object> oldParts) {
		Object oldPart = oldPartsByValue.get(converted);
		if (oldPart != null) {
			oldParts.add(oldPart);
			return;
		}
		switch (converted) {
			case Map<?, ?> object -> object.forEach((name, value) -> {
				oldParts.add(name);
				addOldParts(value, oldParts);
			});
			case List<?> list -> list.forEach(value -> addOldParts(value, oldParts));
			case null, default -> {
			}
		}
	}

	private void addLines(@Nullable Object oldPart, Set<String> lines) {
		switch (oldPart) {
			case String text -> OldReference.colorsIn(text).forEach(color -> {
				String alias = aliasesByColor.get(color);
				if (alias != null) {
					lines.add(color + ": " + alias);
				}
			});
			case Map<?, ?> object -> object.forEach((name, value) -> {
				addLines(name, lines);
				addLines(value, lines);
			});
			case Collection<?> values -> values.forEach(value -> addLines(value, lines));
			case OldFieldBinding binding -> lines.addAll(linesByBinding.computeIfAbsent(binding,
					read -> StopScript.linesThatFit(of(read.nodeParts()))));
			case null, default -> {
			}
		}
	}

}
