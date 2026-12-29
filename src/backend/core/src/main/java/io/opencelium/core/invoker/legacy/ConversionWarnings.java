package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion warnings of 1 conversion, in the order of the file. It keeps the first {@value Conversion#MAX_WARNINGS}
 * warnings and drops the others. A warning that the converter gives goes after the warnings that it gave before. The
 * converter can also take a {@link Slot} at 1 point of the file, and give the warnings of 1 old part later, when it has
 * given other warnings: the warnings of the slot go to the place of the slot, before the later ones.
 */
final class ConversionWarnings {

	private final List<InvokerWarning> warnings = new ArrayList<>();

	void add(XmlElement oldPart, String oldPath, WarningCode code) {
		add(oldPart, () -> oldPath, code);
	}

	/**
	 * Adds a warning with a path that costs work to build, for example the path of a field in a deep body. The path is
	 * built only when the warning is kept, so a file with many warnings builds {@value Conversion#MAX_WARNINGS} paths at
	 * most.
	 */
	void add(XmlElement oldPart, Supplier<String> oldPath, WarningCode code) {
		if (warnings.size() < Conversion.MAX_WARNINGS) {
			warnings.add(new InvokerWarning(oldPart.line(), oldPath.get(), code));
		}
	}

	/**
	 * Takes the place after the warnings kept so far, so that the warnings of 1 old part can be added later, at that
	 * place, when other warnings have come after it. The converter needs this when it can decide the warnings of an old
	 * part only after it converted an old part that comes after it in the file.
	 */
	Slot slot() {
		return new Slot();
	}

	int count() {
		return warnings.size();
	}

	List<InvokerWarning> all() {
		return List.copyOf(warnings);
	}

	/**
	 * A place in the order of the warnings. A warning that the slot gets goes to the place after the warnings that the
	 * slot got before, and before each warning that came after the slot was taken. The list keeps its largest size: the
	 * first warnings in the order of the file stay, so a slot that is after the first {@value Conversion#MAX_WARNINGS}
	 * keeps nothing, and the warning that is last in the list goes out when a warning of the slot is kept. The path of a
	 * warning is built only when the warning is kept.
	 */
	final class Slot {

		private final int start;

		private int next;

		private Slot() {
			this.start = warnings.size();
			this.next = start;
		}

		int start() {
			return start;
		}

		boolean full() {
			return next >= Conversion.MAX_WARNINGS;
		}

		int room() {
			return Math.max(0, Conversion.MAX_WARNINGS - next);
		}

		void add(XmlElement oldPart, Supplier<String> oldPath, WarningCode code) {
			if (full()) {
				return;
			}
			warnings.add(next, new InvokerWarning(oldPart.line(), oldPath.get(), code));
			next++;
			if (warnings.size() > Conversion.MAX_WARNINGS) {
				warnings.removeLast();
			}
		}

	}

}
