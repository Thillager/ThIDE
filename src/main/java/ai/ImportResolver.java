package ai;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

import javax.swing.text.BadLocationException;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ergänzt nach dem Übernehmen eines Vorschlags die fehlenden Imports.
 *
 * Bewusst nicht vom Modell erraten: kleine Modelle erfinden gern Paketnamen.
 * Stattdessen werden die verwendeten Namen im JDK, in den Projektquellen und
 * in den Jars unter libs/ nachgeschlagen (siehe TypeIndex). Ist ein Name nicht
 * eindeutig, wird nichts eingefügt.
 */
final class ImportResolver {

	private static final Pattern NAME = Pattern.compile("(?<![\\w$.])([A-Z][\\w$]*)");
	private static final Pattern IMPORT = Pattern.compile("(?m)^[ \\t]*import\\s+(static\\s+)?([\\w$.]+?)(\\.\\*)?\\s*;");
	private static final Pattern PACKAGE = Pattern.compile("(?m)^[ \\t]*package\\s+([\\w$.]+)\\s*;");
	private static final Pattern DECLARED = Pattern.compile("\\b(?:class|interface|enum|record)\\s+([\\w$]+)");
	private static final Pattern TYPE_PARAMS = Pattern.compile(
		"(?:\\b(?:class|interface|record)\\s+[\\w$]+|\\b(?:public|protected|private|static|final|abstract))\\s*<([^(){;=]*)>");

	private static final Set<String> PYTHON_MODULES = Set.of("os", "sys", "math", "random", "re", "json",
		"time", "datetime", "itertools", "functools", "collections", "pathlib", "subprocess", "shutil",
		"csv", "string", "heapq", "statistics", "threading", "logging");

	private final File file;
	private final TypeIndex index;

	ImportResolver(File file, TypeIndex index) {
		this.file  = file;
		this.index = index;
	}

	static ImportResolver forFile(File file) {
		return new ImportResolver(file,
			file.getName().toLowerCase().endsWith(".java") ? TypeIndex.forProjectOf(file) : null);
	}

	void apply(RSyntaxTextArea textArea, String inserted) {
		String name = file.getName().toLowerCase();
		String source = textArea.getText();
		List<String> lines;
		int offset;
		if (name.endsWith(".java") && index != null) {
			lines = missingJavaImports(source, inserted);
			offset = javaImportOffset(source);
		} else if (name.endsWith(".py")) {
			lines = missingPythonImports(source, inserted);
			offset = pythonImportOffset(source);
		} else {
			return;
		}
		if (lines.isEmpty()) return;

		StringBuilder block = new StringBuilder();
		if (offset > 0 && source.charAt(offset - 1) != '\n') block.append('\n');
		// Nach der package-Zeile eine Leerzeile lassen.
		if (name.endsWith(".java") && PACKAGE.matcher(source).find() && !IMPORT.matcher(source).find()) block.append('\n');
		for (String line : lines) block.append(line).append('\n');
		// Ersten Import durch eine Leerzeile vom folgenden Code trennen.
		if (name.endsWith(".java") && !IMPORT.matcher(source).find()
			&& offset < source.length() && source.charAt(offset) != '\n') block.append('\n');
		try {
			textArea.getDocument().insertString(offset, block.toString(), null);
		} catch (BadLocationException e) {
			throw new IllegalStateException(e);
		}
	}

	// ── Java ─────────────────────────────────────────────────────────────

	List<String> missingJavaImports(String source, String inserted) {
		String code = stripCommentsAndStrings(source);
		Set<String> used = new LinkedHashSet<>();
		Matcher m = NAME.matcher(stripCommentsAndStrings(inserted));
		while (m.find()) used.add(m.group(1));
		if (used.isEmpty()) return List.of();

		Set<String> declared = new HashSet<>();
		Matcher d = DECLARED.matcher(code);
		while (d.find()) declared.add(d.group(1));
		Matcher g = TYPE_PARAMS.matcher(code);
		while (g.find()) {
			for (String part : g.group(1).split(",")) declared.add(part.strip().split("\\s+")[0]);
		}

		Set<String> importedNames = new HashSet<>();
		List<String> wildcards = new ArrayList<>();
		Matcher i = IMPORT.matcher(code);
		while (i.find()) {
			if (i.group(1) != null) continue;
			if (i.group(3) != null) wildcards.add(i.group(2));
			else importedNames.add(i.group(2).substring(i.group(2).lastIndexOf('.') + 1));
		}
		Matcher p = PACKAGE.matcher(code);
		String ownPackage = p.find() ? p.group(1) : "";

		List<String> result = new ArrayList<>();
		for (String type : used) {
			if (declared.contains(type) || importedNames.contains(type)) continue;
			if (wildcards.stream().anyMatch(w -> index.contains(w, type))) continue;
			String pkg = index.packageOf(type, ownPackage);
			if (pkg == null || pkg.isEmpty() || pkg.equals(ownPackage) || pkg.equals("java.lang")) continue;
			result.add("import " + pkg + "." + type + ";");
		}
		return result;
	}

	static int javaImportOffset(String source) {
		int offset = -1;
		Matcher i = IMPORT.matcher(source);
		while (i.find()) offset = i.end();
		if (offset < 0) {
			Matcher p = PACKAGE.matcher(source);
			if (p.find()) offset = p.end();
		}
		if (offset < 0) return 0;
		int newline = source.indexOf('\n', offset);
		return newline < 0 ? source.length() : newline + 1;
	}

	// ── Python ───────────────────────────────────────────────────────────

	static List<String> missingPythonImports(String source, String inserted) {
		String code = inserted.replaceAll("\"[^\"\\n]*\"|'[^'\\n]*'", "\"\"").replaceAll("#[^\\n]*", "");
		List<String> result = new ArrayList<>();
		Matcher m = Pattern.compile("(?<![\\w.])([a-z_]+)\\.[A-Za-z_]").matcher(code);
		while (m.find()) {
			String module = m.group(1);
			if (!PYTHON_MODULES.contains(module) || result.contains("import " + module)) continue;
			// schon importiert, oder eine eigene Variable bzw. ein Parameter dieses Namens
			boolean known = Pattern.compile("(?m)^\\s*(?:import\\s+[^\\n#]*\\b" + module + "\\b"
				+ "|from\\s+\\S+\\s+import\\s+[^\\n#]*\\b" + module + "\\b"
				+ "|" + module + "\\s*=[^=]|def\\s+\\w+\\([^)]*\\b" + module + "\\b)").matcher(source).find();
			if (!known) result.add("import " + module);
		}
		return result;
	}

	static int pythonImportOffset(String source) {
		int offset = 0;
		Matcher i = Pattern.compile("(?m)^(?:import|from)\\s[^\\n(\\\\]*(?:\\n|$)").matcher(source);
		while (i.find()) offset = i.end();
		if (offset > 0) return offset;
		// sonst hinter Kommentarkopf und Modul-Docstring
		Matcher head = Pattern.compile("\\A(?:[ \\t]*(?:#[^\\n]*)?\\n)*(?:(\"\"\"|''')(?s:.*?)\\1[ \\t]*\\n)?").matcher(source);
		return head.find() ? head.end() : 0;
	}

	/** Ersetzt Kommentare sowie String- und Zeichenliterale durch Leerraum, Zeilen bleiben erhalten. */
	static String stripCommentsAndStrings(String code) {
		Matcher m = Pattern.compile(
			"\"\"\"(?s:.*?)(?:\"\"\"|\\z)|\"(?:\\\\.|[^\"\\\\\\n])*+\"?|'(?:\\\\.|[^'\\\\\\n])*+'?|//[^\\n]*|/\\*(?s:.*?)(?:\\*/|\\z)")
			.matcher(code);
		return m.replaceAll(r -> r.group().replaceAll("[^\\n]", " "));
	}
}
