package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// Where each step of an old template file stands, as a reference needs it: the IFs and the LOOPs around it, and the
/// method that a color names. 1 object is for 1 old template file.
final class StepScopes {

	enum LoopKind {

		FOR, FORIN, SPLIT_STRING

	}

	/// What the letter of a LOOP selects. `read` is the reference to the object of `forin` or to the text of
	/// `SplitString`, as a reference to an element compares it, and null without one.
	record LoopSource(LoopKind kind, @Nullable String read) {

		/// Without the reference, which repeats texts of the file.
		@Override
		public String toString() {
			return "LoopSource[kind=" + kind + "]";
		}

	}

	/// 1 IF or LOOP around a step. An IF and a LOOP without a rule have no source.
	record Block(String alias, boolean loop, @Nullable String letter, @Nullable LoopSource source) {

		/// The alias identifies a block. A comparison of the letters, which have no limit, takes too long.
		@Override
		public boolean equals(@Nullable Object other) {
			return other instanceof Block block && alias.equals(block.alias);
		}

		@Override
		public int hashCode() {
			return alias.hashCode();
		}

		/// Without the values of the file.
		@Override
		public String toString() {
			return "Block[loop=" + loop + "]";
		}

	}

	/// A method that a reference can read. `around` are the IFs and the LOOPs around it, from the outer one on.
	record Source(String alias, List<Block> around, boolean answersXml) {

		/// Without the alias, which repeats a text of the file.
		@Override
		public String toString() {
			return "Source[answersXml=" + answersXml + "]";
		}

	}

	private final Map<String, List<OldStep>> methodsByColor;

	private final Map<String, Source> sources = new HashMap<>();

	private final List<Block> around = new ArrayList<>();

	StepScopes(List<OldStep> steps) {
		methodsByColor = OldSteps.methodsByColor(steps);
	}

	void enter(OldStep block, String alias, @Nullable LoopSource source) {
		boolean loop = block.kind() == OldStep.Kind.LOOP;
		around.add(new Block(alias, loop, block.iterator(), source));
	}

	void leave() {
		around.removeLast();
	}

	List<Block> around() {
		return List.copyOf(around);
	}

	/// Only after the conversion of the method: a reference in the method itself or before it has no rule. A color of 2
	/// methods names neither of them.
	void converted(OldStep method, String alias) {
		String color = method.color();
		if (color != null && methodsByColor.get(color).size() == 1) {
			sources.put(color, new Source(alias, around(), method.answersXml()));
		}
	}

	@Nullable Source sourceOf(String color) {
		return sources.get(color);
	}

}
