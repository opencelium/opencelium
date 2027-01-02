package io.opencelium.common.transport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerNameTest {

	@ParameterizedTest
	@ValueSource(strings = { "worker-1", "Worker 1 (München)", "工作-7", "عامل", "Größe 🚀" })
	void isCorrectGivesTrueWhenEachCharacterIsVisible(String name) {
		assertTrue(WorkerName.isCorrect(name));
	}

	/// With such a character, the name of a false worker looks like the name of a real one, but it is not equal.
	@ParameterizedTest(name = "U+{0}")
	@ValueSource(strings = { "00AD", "034F", "061C", "115F", "1160", "17B4", "17B5", "180B", "180E", "180F", "200B",
			"200D", "200E", "2028", "2029", "202E", "2060", "2065", "2066", "206F", "2800", "3164", "FE00", "FE0F", "FEFF",
			"FFA0", "FFF0", "FFF8", "FFF9", "13441", "13442", "16FE4", "1D159", "1D173", "E0001", "E0041", "E0100",
			"E0FFF" })
	void isCorrectGivesFalseWhenTheNameHasAnInvisibleCharacter(String hexadecimal) {
		String invisible = Character.toString(Integer.parseInt(hexadecimal, 16));

		assertAll(() -> assertFalse(WorkerName.isCorrect(invisible + "worker-1"), "at the start"),
				() -> assertFalse(WorkerName.isCorrect("worker" + invisible + "-1"), "inside"),
				() -> assertFalse(WorkerName.isCorrect("worker-1" + invisible), "at the end"));
	}

	@Test
	void isCorrectGivesFalseWhenTheNameStartsOrEndsWithASpace() {
		assertAll(() -> assertFalse(WorkerName.isCorrect(" worker-1"), "at the start"),
				() -> assertFalse(WorkerName.isCorrect("worker-1 "), "at the end"),
				() -> assertFalse(WorkerName.isCorrect(" "), "only a space"));
	}

	/// It looks like the normal space, so the name of a false worker looks like the name of a real one.
	@ParameterizedTest(name = "U+{0}")
	@ValueSource(strings = { "00A0", "1680", "2000", "2003", "2007", "200A", "202F", "205F", "3000" })
	void isCorrectGivesFalseWhenTheNameHasAnotherSpaceThanTheNormalOne(String hexadecimal) {
		String space = Character.toString(Integer.parseInt(hexadecimal, 16));

		assertAll(() -> assertFalse(WorkerName.isCorrect(space + "Worker 1"), "at the start"),
				() -> assertFalse(WorkerName.isCorrect("Worker" + space + "1"), "inside"),
				() -> assertFalse(WorkerName.isCorrect("Worker 1" + space), "at the end"));
	}

	@Test
	void isCorrectGivesFalseWhenTheNameHasAControlCharacter() {
		assertAll(() -> assertFalse(WorkerName.isCorrect("wor\tker"), "a tab"),
				() -> assertFalse(WorkerName.isCorrect("worker\n"), "a line feed at the end"),
				() -> assertFalse(WorkerName.isCorrect("wor\u0085ker"), "the control character U+0085"));
	}

}
