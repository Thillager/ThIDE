package lsp;

import org.fife.ui.autocomplete.BasicCompletion;
import org.fife.ui.autocomplete.CompletionProvider;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Ein Vorschlag des Language-Servers samt Zusatzänderungen (z. B. import-Zeilen). */
class LspCompletion extends BasicCompletion {

	private final Map<String, Object> item;
	private final LspClient client;
	private final RSyntaxTextArea textArea;

	LspCompletion(CompletionProvider provider, String text, String detail,
		Map<String, Object> item, LspClient client, RSyntaxTextArea textArea) {
		super(provider, text, detail);
		this.item     = item;
		this.client   = client;
		this.textArea = textArea;
	}

	void applyAdditionalEdits() {
		Object edits = item.get("additionalTextEdits");
		// Manche Server liefern die Imports erst auf Nachfrage.
		if (edits == null && client.isAlive()) {
			try {
				Object resolved = client.sendRequest("completionItem/resolve", item).get(1, TimeUnit.SECONDS);
				if (resolved instanceof Map<?, ?> map) edits = map.get("additionalTextEdits");
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			} catch (Exception ex) {
				return; // ohne Zusatzänderungen bleibt die Vervollständigung trotzdem eingefügt
			}
		}
		if (!(edits instanceof List<?> list) || list.isEmpty()) return;

		// Erst alle Positionen berechnen, dann von hinten nach vorne ersetzen.
		record Edit(int start, int end, String text) {}
		List<Edit> result = new ArrayList<>();
		try {
			for (Object o : list) {
				Map<?, ?> edit  = (Map<?, ?>) o;
				Map<?, ?> range = (Map<?, ?>) edit.get("range");
				result.add(new Edit(offset((Map<?, ?>) range.get("start")), offset((Map<?, ?>) range.get("end")),
						String.valueOf(edit.get("newText")).replace("\r", "")));
			}
			result.sort(Comparator.comparingInt(Edit::start).reversed());
			textArea.beginAtomicEdit();
			try {
				for (Edit e : result) textArea.replaceRange(e.text(), e.start(), e.end());
			} finally {
				textArea.endAtomicEdit();
			}
		} catch (Exception ex) {
			// ungültiger Bereich: Dokument nicht weiter anfassen
		}
	}

	private int offset(Map<?, ?> position) throws javax.swing.text.BadLocationException {
		int line = ((Number) position.get("line")).intValue();
		int character = ((Number) position.get("character")).intValue();
		return textArea.getLineStartOffset(line) + character;
	}
}