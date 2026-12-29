package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

final class ConversionWarnings {

	private final List<InvokerWarning> warnings = new ArrayList<>();

	void add(XmlElement oldPart, String oldPath, WarningCode code) {
		add(oldPart, () -> oldPath, code);
	}

	void add(XmlElement oldPart, Supplier<String> oldPath, WarningCode code) {
		if (warnings.size() < Conversion.MAX_WARNINGS) {
			warnings.add(new InvokerWarning(oldPart.line(), oldPath.get(), code));
		}
	}

	Slot slot() {
		return new Slot();
	}

	int count() {
		return warnings.size();
	}

	List<InvokerWarning> all() {
		return List.copyOf(warnings);
	}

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
