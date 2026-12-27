package ai;

import org.fife.ui.autocomplete.BasicCompletion;
import org.fife.ui.autocomplete.CompletionProvider;

/** Reine Anzeige, was die KI gerade tut. Übernehmen ändert den Text nicht. */
class AiStatus extends BasicCompletion {

	private final String message;

	AiStatus(CompletionProvider provider, String alreadyEntered, String message) {
		super(provider, alreadyEntered);
		this.message = message;
	}

	@Override public String getSummary() { return "KI: " + message; }

	@Override public String toString() { return "KI ▸ " + message; }
}
