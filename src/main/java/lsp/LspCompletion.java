package lsp;

import editor.Indent;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.TextEdit;
import org.fife.ui.autocomplete.BasicCompletion;
import org.fife.ui.autocomplete.CompletionProvider;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Ein Vorschlag des Language-Servers samt Zusatzänderungen (z. B. import-Zeilen). */
class LspCompletion extends BasicCompletion {

	private final CompletionItem item;
	private final LspClient client;
	private final RSyntaxTextArea textArea;

	LspCompletion(CompletionProvider provider, String text, String detail,
		CompletionItem item, LspClient client, RSyntaxTextArea textArea) {
		super(provider, text, detail);
		this.item     = item;
		this.client   = client;
		this.textArea = textArea;
	}

	void applyAdditionalEdits() {
		List<TextEdit> edits = item.getAdditionalTextEdits();
		// Manche Server liefern die Imports erst auf Nachfrage.
		if (edits == null && client != null) {
			CompletionItem resolved = client.resolve(item);
			if (resolved != null) edits = resolved.getAdditionalTextEdits();
		}
		if (edits == null || edits.isEmpty()) return;

		// Erst alle Positionen berechnen, dann von hinten nach vorne ersetzen.
		record Edit(int start, int end, String text) {}
		List<Edit> result = new ArrayList<>();
		try {
			for (TextEdit edit : edits) {
				String text = edit.getNewText().replace("\r", "");
				int tabSize = textArea.getTabSize();
				int unit = Indent.unit(textArea.getText(), 4, tabSize);
				text = edit.getRange().getStart().getCharacter() == 0
						? Indent.toTabs(text, unit) : Indent.toTabsAfterFirstLine(text, unit);
				result.add(new Edit(offset(edit.getRange().getStart()), offset(edit.getRange().getEnd()), text));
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

	private int offset(Position position) throws javax.swing.text.BadLocationException {
		return textArea.getLineStartOffset(position.getLine()) + position.getCharacter();
	}
}