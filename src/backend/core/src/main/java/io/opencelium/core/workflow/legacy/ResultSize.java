package io.opencelium.core.workflow.legacy;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.shared.JsonSize;

/// The size of the converted file so far. A reference or a stop script can be much longer than the old text, so an old
/// file below the limit could fill the memory. Not each punctuation counts, so the size is never above the real one.
final class ResultSize {

	private long bytes;

	<T extends @Nullable Object> T add(T part) {
		bytes += JsonSize.of(part);
		requireRoomFor(0);
		return part;
	}

	void remove(@Nullable Object part) {
		bytes -= JsonSize.of(part);
	}

	/// For a part that is not complete yet: 1 text can already be too long.
	void requireRoomFor(int characters) {
		if (bytes + characters > TemplateFileRules.MAX_BYTES) {
			throw new ResultTooLargeException();
		}
	}

	long mark() {
		return bytes;
	}

	/// Takes back what was added after the mark, for a part that is not kept.
	void resetTo(long mark) {
		bytes = mark;
	}

}
