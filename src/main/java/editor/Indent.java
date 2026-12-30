package editor;

import java.util.Map;
import java.util.TreeMap;

/** Wandelt Einrückungen aus Leerzeichen in Tabs um. */
public final class Indent {

	private Indent() {}

	/**
	 * Wie viele Leerzeichen entsprechen in diesem Text einer Ebene? Das ist der
	 * häufigste Einrückungsschritt, höchstens die Tab-Breite.
	 */
	public static int unit(String text, int fallback, int tabSize) {
		Map<Integer, Integer> steps = new TreeMap<>();
		int previous = 0;
		for (String line : text.split("\n")) {
			int i = 0;
			while (i < line.length() && line.charAt(i) == ' ') i++;
			if (i == line.length() || line.charAt(i) == '\t' || line.charAt(i) == '*') continue;
			if (i - previous >= 2) steps.merge(i - previous, 1, Integer::sum);
			previous = i;
		}
		int best = fallback;
		int count = 0;
		for (Map.Entry<Integer, Integer> e : steps.entrySet()) {
			if (e.getValue() >= count) {
				best = e.getKey();
				count = e.getValue();
			}
		}
		return Math.max(1, Math.min(best, tabSize));
	}

	/** Alle Zeilen, einschließlich der ersten. */
	public static String toTabs(String text, int unit) {
		String[] lines = text.split("\n", -1);
		for (int i = 0; i < lines.length; i++) lines[i] = line(lines[i], unit);
		return String.join("\n", lines);
	}

	/** Für Text, der mitten in einer Zeile eingefügt wird: erst ab der zweiten Zeile. */
	public static String toTabsAfterFirstLine(String text, int unit) {
		int first = text.indexOf('\n');
		return first < 0 ? text : text.substring(0, first + 1) + toTabs(text.substring(first + 1), unit);
	}

	/** Übrig bleiben höchstens Leerzeichen zur Ausrichtung, z. B. vor dem "*" im Javadoc. */
	private static String line(String line, int unit) {
		int i = 0;
		int width = 0;
		for (; i < line.length(); i++) {
			char c = line.charAt(i);
			if (c == ' ') width++;
			else if (c == '\t') width = (width / unit + 1) * unit;
			else break;
		}
		return "\t".repeat(width / unit) + " ".repeat(width % unit) + line.substring(i);
	}
}