package io.opencelium.startup.setup.prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.SequencedMap;

public final class Screen {

	static final int WIDTH = 76;

	static final int LABEL_WIDTH = 16;

	static final String MARGIN = "  ";

	private static final String RULE_CHAR = "-";

	private static final String BULLET = "- ";

	private Screen() {
	}

	public static String rule() {
		return MARGIN + RULE_CHAR.repeat(WIDTH - MARGIN.length());
	}

	static String padded(String label) {
		return label + " ".repeat(Math.max(LABEL_WIDTH - label.length(), 1));
	}

	public static List<String> box(String title, SequencedMap<String, String> rows) {
		List<String> contents = rows.entrySet().stream()
				.map(row -> MARGIN + padded(row.getKey()) + row.getValue()).toList();
		int inner = Math.max(WIDTH - MARGIN.length() - 2,
				contents.stream().mapToInt(String::length).max().orElse(0) + MARGIN.length());
		String head = RULE_CHAR.repeat(2) + " " + title + " ";
		List<String> lines = new ArrayList<>();
		lines.add(MARGIN + "+" + head + RULE_CHAR.repeat(Math.max(0, inner - head.length())) + "+");
		lines.add(MARGIN + "|" + " ".repeat(inner) + "|");
		for (String content : contents) {
			lines.add(MARGIN + "|" + content + " ".repeat(inner - content.length()) + "|");
		}
		lines.add(MARGIN + "|" + " ".repeat(inner) + "|");
		lines.add(MARGIN + "+" + RULE_CHAR.repeat(inner) + "+");
		return lines;
	}

	public static List<String> list(String title, List<String> items) {
		List<String> lines = new ArrayList<>();
		lines.add(MARGIN + title);
		for (String item : items) {
			lines.add(MARGIN + MARGIN + BULLET + item);
		}
		return lines;
	}

}
