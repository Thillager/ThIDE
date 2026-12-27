package ai;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Baut die Anfragen an das Modell und bereinigt dessen Antworten. Zustandslos. */
final class Suggester {

	private static final int MAX_PREFIX = 4000;
	private static final int MAX_SUFFIX = 1500;
	private static final int MAX_LINES  = 12;

	/** Eine Variante: nur die aktuelle Zeile oder ein ganzer Block, mit eigener "Kreativität". */
	record Variant(boolean singleLine, double temperature) {}

	private static final List<Variant> VARIANTS = List.of(
		new Variant(true, 0.0), new Variant(false, 0.2), new Variant(false, 0.6),
		new Variant(true, 0.8), new Variant(false, 0.9));

	private Suggester() {}

	static List<Variant> variants(int count) {
		int n = Math.max(1, Math.min(count, VARIANTS.size()));
		// Bei nur einem Vorschlag ist der Block nützlicher als die einzelne Zeile.
		return n == 1 ? List.of(VARIANTS.get(1)) : VARIANTS.subList(0, n);
	}

	static Map<String, Object> request(OllamaClient.Model model, String fileName,
		String prefix, String suffix, Variant variant, int seed) {
		String before = prefix.length() > MAX_PREFIX ? prefix.substring(prefix.length() - MAX_PREFIX) : prefix;
		String after  = suffix.length() > MAX_SUFFIX ? suffix.substring(0, MAX_SUFFIX) : suffix;

		Map<String, Object> options = new LinkedHashMap<>();
		options.put("temperature", variant.temperature());
		options.put("seed", seed);
		options.put("num_predict", variant.singleLine() ? 64 : 200);
		options.put("num_ctx", 4096);

		Map<String, Object> body = new LinkedHashMap<>();
		body.put("model", model.name());
		if (model.supportsInsert()) {
			body.put("prompt", before);
			// Bei leerem suffix nimmt Ollama die Chat-Vorlage: das Modell
			// "antwortet" dann auf die Datei, statt sie fortzusetzen.
			body.put("suffix", after.isEmpty() ? "\n" : after);
		} else {
			body.put("system", "You are a code completion engine. Reply with ONLY the code that belongs "
				+ "at <CURSOR>. No explanations, no markdown, do not repeat existing code.");
			body.put("prompt", "File: " + fileName + "\n" + before + "<CURSOR>" + after);
		}
		if (model.supportsThinking()) body.put("think", false);
		body.put("keep_alive", "10m");
		body.put("options", options);
		return body;
	}

	private static final java.util.regex.Pattern PROSE = java.util.regex.Pattern.compile(
		"^(?:(?:The|This|These|Here|Sure|Certainly|It|Based|Below|Der|Die|Das|Dieser|Diese|Hier)(?:'s)?[ ,]+"
		+ "[A-Za-z]+[ ,]+[A-Za-z]+|\\d\\. \\*\\*|#{2,} |\\*\\*[A-Z])");

	/** Erklärt das Modell etwas, statt Code zu liefern? In Kommentaren und Textdateien ist Prosa erlaubt. */
	static boolean isProse(String text, String prefix, String fileName) {
		String name = fileName.toLowerCase();
		if (name.endsWith(".md") || name.endsWith(".txt")) return false;
		String line = prefix.substring(prefix.lastIndexOf('\n') + 1).strip();
		if (line.contains("//") || line.startsWith("*") || line.startsWith("/*") || line.startsWith("#")
			|| line.contains("\"")) return false;
		return PROSE.matcher(text.stripLeading()).find();
	}

	/**
	 * Macht aus der Modellantwort einen einfügbaren Text, oder "" wenn nichts
	 * Brauchbares übrig bleibt.
	 */
	static String clean(String raw, String prefix, String suffix, boolean singleLine) {
		String s = raw.replace("\r", "");
		// Markdown-Codeblock auspacken
		int fence = s.indexOf("```");
		if (fence >= 0 && s.substring(0, fence).isBlank()) {
			int start = s.indexOf('\n', fence);
			s = start < 0 ? "" : s.substring(start + 1);
		}
		int end = s.indexOf("```");
		if (end >= 0) s = s.substring(0, end);
		// Steuer-Tokens, die manche Modelle mit ausgeben
		s = s.replaceAll("(?s)(<\\|[a-zA-Z_]+\\|>|<｜[^｜]*｜>|<CURSOR>|</?(?:PRE|SUF|MID|EOT)>).*", "");

		String linePrefix = prefix.substring(prefix.lastIndexOf('\n') + 1);
		String typed = linePrefix.strip();
		// Wiederholt das Modell die angefangene Zeile, diesen Teil entfernen.
		if (typed.length() >= 3 && s.stripLeading().startsWith(typed)) {
			s = s.stripLeading().substring(typed.length());
		} else if (typed.isEmpty()) {
			// Die Einrückung steht schon im Editor.
			s = s.replaceFirst("^[ \\t]+", "");
		}

		String[] lines = s.stripTrailing().split("\n", -1);
		StringBuilder result = new StringBuilder();
		boolean content = false;
		for (int i = 0; i < lines.length && i < MAX_LINES; i++) {
			if (i > 0) result.append('\n');
			result.append(lines[i]);
			content |= !lines[i].isBlank();
			if (singleLine && content) break;
		}
		s = result.toString().stripTrailing();

		// Nichts verdoppeln, was schon hinter dem Cursor steht (z. B. ")" oder "}").
		String restOfLine = suffix.substring(0, suffix.indexOf('\n') < 0 ? suffix.length() : suffix.indexOf('\n')).strip();
		if (!restOfLine.isEmpty() && s.endsWith(restOfLine)) {
			s = s.substring(0, s.length() - restOfLine.length()).stripTrailing();
		}
		String next = suffix.lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("");
		int lastBreak = s.lastIndexOf('\n');
		if (lastBreak >= 0 && s.substring(lastBreak + 1).strip().equals(next) && next.matches("[})\\];,]+")) {
			s = s.substring(0, lastBreak).stripTrailing();
		}
		return s.isBlank() ? "" : s;
	}
}
