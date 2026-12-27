package ai;

import org.fife.ui.autocomplete.BasicCompletion;
import org.fife.ui.autocomplete.CompletionProvider;

/** Ein KI-Vorschlag: in der Liste einzeilig, im Beschreibungsfenster vollständig. */
public class AiCompletion extends BasicCompletion {

	private final String label;
	private final String inserted;

	AiCompletion(CompletionProvider provider, String alreadyEntered, String inserted) {
		super(provider, alreadyEntered + inserted);
		this.inserted = inserted;
		this.label = label(alreadyEntered + inserted);
	}

	static String label(String text) {
		String[] lines = text.strip().split("\n");
		String first = lines[0].strip();
		if (first.length() > 70) first = first.substring(0, 69) + "…";
		return "KI ▸ " + first + (lines.length > 1 ? "  (+" + (lines.length - 1) + " Zeilen)" : "");
	}

	String inserted() { return inserted; }

	@Override
	public String getSummary() {
		return "<html><b>KI-Vorschlag</b><pre>" + (getReplacementText())
			.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\t", "    ") + "</pre></html>";
	}

	@Override
	public String toString() { return label; }
}
