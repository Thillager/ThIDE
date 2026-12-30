package ai;

import editor.Indent;
import org.fife.ui.autocomplete.Completion;
import org.fife.ui.autocomplete.DefaultCompletionProvider;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/**
 * Die bisherige wortbasierte Vervollständigung mit KI-Vorschlägen oben drüber.
 *
 * AutoCompletion fragt Vorschläge synchron auf dem EDT ab, ein Modell braucht
 * aber länger. Deshalb kommen die Wörter sofort, die KI wird im Hintergrund
 * gefragt, und jeder eintreffende Vorschlag aktualisiert das offene Fenster.
 */
public class AiCompletionProvider extends DefaultCompletionProvider {

	private static final int DEBOUNCE_MS = 150;

	private final AiService service;
	private final String fileName;
	private final IntSupplier suggestionCount;
	private final Consumer<String> errorLog;
	private final Consumer<String> infoLog;
	private Runnable onSuggestion = () -> {};

	// Alle folgenden Felder werden nur auf dem EDT angefasst.
	private final List<String> suggestions = new ArrayList<>();
	private String anchorPrefix;
	private String anchorSuffix;
	private Future<?> running;
	private Timer debounce;
	private int session;
	private boolean errorReported;
	private boolean justRequested;
	private boolean pending;
	private String lastRaw = "";

	public AiCompletionProvider(AiService service, String fileName, IntSupplier suggestionCount,
		Consumer<String> errorLog, Consumer<String> infoLog) {
		this.service         = service;
		this.fileName        = fileName;
		this.suggestionCount = suggestionCount;
		this.errorLog        = errorLog;
		this.infoLog         = infoLog;
		setAutoActivationRules(true, ".");
	}

	void setOnSuggestion(Runnable onSuggestion) { this.onSuggestion = onSuggestion; }

	@Override
	protected List<Completion> getCompletionsImpl(JTextComponent comp) {
		String prefix;
		String suffix;
		try {
			int caret = comp.getCaretPosition();
			int length = comp.getDocument().getLength();
			prefix = comp.getDocument().getText(0, caret);
			suffix = comp.getDocument().getText(caret, length - caret);
		} catch (BadLocationException e) {
			return new ArrayList<>();
		}
		if (!stillValid(prefix, suffix)) request(comp, prefix, suffix);

		String entered = getAlreadyEnteredText(comp);
		List<Completion> result = new ArrayList<>();
		String typedSinceRequest = prefix.substring(anchorPrefix.length());
		for (String s : suggestions) {
			// Wer den Vorschlag abtippt, behält den Rest davon.
			if (s.startsWith(typedSinceRequest) && s.length() > typedSinceRequest.length()) {
				result.add(new AiCompletion(this, entered, s.substring(typedSinceRequest.length())));
			}
		}
		if (result.isEmpty()) {
			if (service.activeModel() == null) result.add(new AiStatus(this, entered, "Modell wird noch geladen …"));
			else if (pending) result.add(new AiStatus(this, entered, "rechnet …"));
			else if (!prefix.isBlank()) result.add(new AiStatus(this, entered, "kein Vorschlag (Strg+Leertaste: neu)"));
		}
		// Ohne getippten Anfang wäre das die komplette Wortliste und würde die KI verdecken.
		if (!entered.isEmpty()) {
			List<Completion> words = super.getCompletionsImpl(comp);
			if (words != null) result.addAll(words);
		}
		return result;
	}

	private boolean stillValid(String prefix, String suffix) {
		if (anchorPrefix == null || service.activeModel() == null || !suffix.equals(anchorSuffix) || !prefix.startsWith(anchorPrefix)) return false;
		String typed = prefix.substring(anchorPrefix.length());
		if (typed.isEmpty()) return true;
		return suggestions.stream().anyMatch(s -> s.startsWith(typed) && s.length() > typed.length());
	}

	private void request(JTextComponent comp, String prefix, String suffix) {
		cancel();
		anchorPrefix = prefix;
		anchorSuffix = suffix;
		justRequested = true;
		SwingUtilities.invokeLater(() -> justRequested = false);
		if (service.activeModel() == null || prefix.isBlank() && suffix.isBlank()) return;
		pending = true;
		int mySession = session;
		debounce = new Timer(DEBOUNCE_MS, e -> start(comp, prefix, suffix, mySession));
		debounce.setRepeats(false);
		debounce.start();
	}

	private void start(JTextComponent comp, String prefix, String suffix, int mySession) {
		OllamaClient.Model model = service.activeModel();
		if (mySession != session || model == null) return;
		int count = suggestionCount.getAsInt();
		long started = System.currentTimeMillis();
		int tabSize = comp instanceof javax.swing.JTextArea area ? area.getTabSize() : 4;
		int documentUnit = Indent.unit(prefix + suffix, 4, tabSize);
		running = service.executor().submit(() -> {
			List<Suggester.Variant> variants = Suggester.variants(count);
			for (int i = 0; i < variants.size() && !Thread.currentThread().isInterrupted(); i++) {
				try {
					Suggester.Variant v = variants.get(i);
					String raw = service.client().generate(
						Suggester.request(model, fileName, prefix, suffix, v, i + 1));
					String cleaned = Suggester.clean(raw, prefix, suffix, v.singleLine());
					String text = Suggester.isProse(cleaned, prefix, fileName) ? ""
						: Indent.toTabsAfterFirstLine(cleaned, Indent.unit(cleaned, documentUnit, tabSize));
					SwingUtilities.invokeLater(() -> {
						if (mySession == session) lastRaw = raw;
						deliver(comp, mySession, text);
					});
				} catch (InterruptedException e) {
					return;
				} catch (IOException e) {
					SwingUtilities.invokeLater(() -> report(mySession, e.getMessage()));
					return;
				}
			}
			SwingUtilities.invokeLater(() -> finish(mySession, System.currentTimeMillis() - started));
		});
	}

	private void deliver(JTextComponent comp, int mySession, String text) {
		if (mySession != session || text.isEmpty() || suggestions.contains(text)) return;
		// Nur anzeigen, wenn der Cursor noch dort steht, wo gefragt wurde.
		int typed = comp.getCaretPosition() - anchorPrefix.length();
		if (typed < 0 || !textAt(comp, 0, anchorPrefix.length()).equals(anchorPrefix)
			|| !text.startsWith(textAt(comp, anchorPrefix.length(), typed))) return;
		suggestions.add(text);
		onSuggestion.run();
	}

	/** Alle Varianten sind beantwortet. Blieb nichts übrig, das sichtbar sagen. */
	private void finish(int mySession, long millis) {
		if (mySession != session) return;
		pending = false;
		if (!suggestions.isEmpty()) return;
		String raw = lastRaw.strip().replace("\n", "\\n");
		infoLog.accept("Kein brauchbarer Vorschlag nach " + String.format(java.util.Locale.GERMANY, "%.1f", millis / 1000.0)
			+ " s. Letzte Antwort des Modells: " + (raw.isEmpty() ? "(leer)" : "\"" + raw.substring(0, Math.min(80, raw.length())) + "\""));
		onSuggestion.run();
	}

	private static String textAt(JTextComponent comp, int offset, int length) {
		try {
			return comp.getDocument().getText(offset, length);
		} catch (BadLocationException e) {
			return "\0";
		}
	}

	private void report(int mySession, String message) {
		if (mySession != session) return;
		pending = false;
		anchorPrefix = null;
		if (errorReported) return;
		errorReported = true;
		errorLog.accept("Anfrage an das Modell fehlgeschlagen: " + message);
	}

	/**
	 * Wurde im laufenden EDT-Ereignis gerade neu angefragt? Dann blendet die
	 * Bibliothek das Fenster nur aus, weil noch kein Wort passt - die Anfrage
	 * darf deshalb nicht abgebrochen werden.
	 */
	boolean justRequested() { return justRequested; }

	/** Verwirft laufende Anfragen; das Modell hört dann auf zu rechnen. */
	public void cancel() {
		session++;
		pending = false;
		lastRaw = "";
		if (debounce != null) debounce.stop();
		if (running != null) running.cancel(true);
		suggestions.clear();
		anchorPrefix = null;
		anchorSuffix = null;
	}
}